package com.colab.kolabshop.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class CrawledCatalogRefreshRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(CrawledCatalogRefreshRunner.class);

    private final KolabShopCatalogCrawlerService crawlerService;
    private final boolean runOnStartup;

    public CrawledCatalogRefreshRunner(
            KolabShopCatalogCrawlerService crawlerService,
            @Value("${kolab.crawler.run-on-startup:false}") boolean runOnStartup
    ) {
        this.crawlerService = crawlerService;
        this.runOnStartup = runOnStartup;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!runOnStartup) {
            return;
        }
        KolabShopCatalogCrawlerService.CrawlResult result = crawlerService.crawlExperimentProductsToSnapshot();
        log.info("Crawled catalog snapshot refresh finished: {} products, {} warnings",
                result.products().size(),
                result.warnings().size());
    }
}
