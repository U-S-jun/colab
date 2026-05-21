package com.colab.kolabshop.service;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class SqlInsertParser {
    private static final Pattern INSERT_HEADER_PATTERN = Pattern.compile(
            "INSERT INTO\\s+`?([A-Za-z0-9_]+)`?\\s*(?:\\((.*)\\))?\\s*$",
            Pattern.DOTALL
    );
    private static final Pattern COLUMN_PATTERN = Pattern.compile("`?([A-Za-z0-9_]+)`?");
    private static final Pattern INTEGER_PATTERN = Pattern.compile("-?\\d+");
    private static final Pattern DECIMAL_PATTERN = Pattern.compile("-?\\d+\\.\\d+");

    public List<String> insertStatements(String text) {
        List<String> statements = new ArrayList<>();
        int cursor = 0;
        while (true) {
            int start = text.indexOf("INSERT INTO", cursor);
            if (start == -1) {
                return statements;
            }

            boolean inString = false;
            boolean escaped = false;
            for (int index = start; index < text.length(); index++) {
                char character = text.charAt(index);
                if (inString) {
                    if (escaped) {
                        escaped = false;
                    } else if (character == '\\') {
                        escaped = true;
                    } else if (character == '\'') {
                        inString = false;
                    }
                    continue;
                }
                if (character == '\'') {
                    inString = true;
                } else if (character == ';') {
                    statements.add(text.substring(start, index + 1));
                    cursor = index + 1;
                    break;
                }
                if (index == text.length() - 1) {
                    return statements;
                }
            }
        }
    }

    public ParsedInsert parse(String statement) {
        int valuesIndex = statement.lastIndexOf(" VALUES ");
        if (valuesIndex < 0) {
            throw new IllegalArgumentException("INSERT statement has no VALUES clause");
        }
        String header = statement.substring(0, valuesIndex).trim();
        String rawValues = statement.substring(valuesIndex + " VALUES ".length(), statement.length() - 1).trim();

        Matcher matcher = INSERT_HEADER_PATTERN.matcher(header);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Unsupported INSERT statement header: " + header);
        }

        String tableName = matcher.group(1);
        String rawColumns = matcher.group(2) == null ? "" : matcher.group(2);
        List<String> columns = new ArrayList<>();
        Matcher columnMatcher = COLUMN_PATTERN.matcher(rawColumns);
        while (columnMatcher.find()) {
            columns.add(columnMatcher.group(1));
        }
        return new ParsedInsert(tableName, columns, parseRows(rawValues));
    }

    private List<List<Object>> parseRows(String rawValues) {
        List<List<Object>> rows = new ArrayList<>();
        List<Object> currentRow = new ArrayList<>();
        StringBuilder currentField = new StringBuilder();
        boolean insideString = false;
        boolean escaped = false;
        boolean insideRow = false;

        for (int index = 0; index < rawValues.length(); index++) {
            char character = rawValues.charAt(index);
            if (insideString) {
                currentField.append(character);
                if (escaped) {
                    escaped = false;
                } else if (character == '\\') {
                    escaped = true;
                } else if (character == '\'') {
                    insideString = false;
                }
                continue;
            }

            if (character == '\'') {
                insideString = true;
                currentField.append(character);
                continue;
            }
            if (character == '(' && !insideRow) {
                insideRow = true;
                currentRow = new ArrayList<>();
                currentField = new StringBuilder();
                continue;
            }
            if (character == ',' && insideRow) {
                currentRow.add(convertValue(currentField.toString().trim()));
                currentField = new StringBuilder();
                continue;
            }
            if (character == ')' && insideRow) {
                currentRow.add(convertValue(currentField.toString().trim()));
                rows.add(currentRow);
                insideRow = false;
                currentRow = new ArrayList<>();
                currentField = new StringBuilder();
                continue;
            }
            if (insideRow) {
                currentField.append(character);
            }
        }
        return rows;
    }

    private Object convertValue(String token) {
        if ("NULL".equalsIgnoreCase(token)) {
            return null;
        }
        if (token.startsWith("'") && token.endsWith("'")) {
            return unescape(token.substring(1, token.length() - 1));
        }
        if (INTEGER_PATTERN.matcher(token).matches()) {
            try {
                return Integer.parseInt(token);
            } catch (NumberFormatException exception) {
                return Long.parseLong(token);
            }
        }
        if (DECIMAL_PATTERN.matcher(token).matches()) {
            return Double.parseDouble(token);
        }
        return token;
    }

    private String unescape(String value) {
        StringBuilder builder = new StringBuilder();
        boolean escaped = false;
        for (char character : value.toCharArray()) {
            if (escaped) {
                builder.append(switch (character) {
                    case '0' -> '\0';
                    case 'n' -> '\n';
                    case 'r' -> '\r';
                    case 't' -> '\t';
                    case 'Z' -> '\u001A';
                    case '\\' -> '\\';
                    case '\'' -> '\'';
                    case '"' -> '"';
                    default -> character;
                });
                escaped = false;
            } else if (character == '\\') {
                escaped = true;
            } else {
                builder.append(character);
            }
        }
        if (escaped) {
            builder.append('\\');
        }
        return builder.toString();
    }

    public record ParsedInsert(String tableName, List<String> columns, List<List<Object>> rows) {
    }
}
