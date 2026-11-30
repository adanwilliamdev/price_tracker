package tracker;

/** Abstração do scraper (permite trocar por um stub nos testes). */
public interface PriceFetcher {
    Scraper.ScrapeResult scrape(String url);
}
