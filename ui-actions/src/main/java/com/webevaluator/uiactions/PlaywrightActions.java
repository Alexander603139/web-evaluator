package com.webevaluator.uiactions;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.WaitForSelectorState;
import com.microsoft.playwright.options.WaitUntilState;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.Page;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

@Slf4j
public class PlaywrightActions implements AutoCloseable {

    private final Playwright playwright;
    private final Browser browser;
    @Getter
    private final BrowserContext context;
    @Getter
    private final Page page;
    private final Random random = new Random();

    @Getter
    private final List<PageError> pageErrors = new ArrayList<>();
    @Getter
    private final List<NetworkError> networkErrors = new ArrayList<>();

    public PlaywrightActions() {
        this.playwright = Playwright.create();
        this.browser = playwright.chromium().launch(new BrowserType.LaunchOptions()
                .setHeadless(true)
                .setArgs(Arrays.asList("--no-sandbox", "--disable-setuid-sandbox")));
        this.context = browser.newContext();
        this.page = context.newPage();

        page.onPageError(error -> {
            log.warn("JS error: {}", error);
            pageErrors.add(new PageError(error, null));
        });

        page.onRequestFailed(request ->
                networkErrors.add(new NetworkError(
                        request.url(),
                        request.method(),
                        request.failure() != null ? request.failure() : "unknown"
                ))
        );
    }

    public String collectPageSignature() {
        try {
            Object res = page.evaluate("""
                () => {
                    const inputs = document.querySelectorAll('input, select, textarea').length;
                    const buttons = document.querySelectorAll('button, [role="button"]').length;
                    const links = document.querySelectorAll('a').length;
                    const forms = document.querySelectorAll('form').length;
                    const interactiveTexts = Array.from(document.querySelectorAll('button, a, label'))
                        .map(el => (el.innerText || el.getAttribute('aria-label') || '').trim())
                        .filter(t => t.length > 0 && t.length < 60)
                        .slice(0, 40);
                    const fields = Array.from(document.querySelectorAll('input, textarea')).slice(0, 20).map(el => ({
                        name: el.getAttribute('name') || '',
                        placeholder: el.getAttribute('placeholder') || '',
                        type: (el.getAttribute('type') || el.tagName).toLowerCase()
                    }));
                    return JSON.stringify({
                        title: document.title || '',
                        url: location.href,
                        inputs, buttons, links, forms,
                        interactiveTexts,
                        fields
                    });
                }
            """);
            return res != null ? res.toString() : null;
        } catch (Exception e) {
            log.warn("Failed to collect page signature: {}", e.getMessage());
            return null;
        }
    }

    public byte[] takeViewportScreenshot() {
        return page.screenshot(new Page.ScreenshotOptions().setFullPage(false));
    }

    public void pressEscape() {
        page.keyboard().press("Escape");
        wait(100);
    }

    public void closeModalIfPresent() {
        try {
            String[] selectors = {
                    "button[aria-label*='lose']", "button[aria-label*='Close']",
                    "[data-testid='close-modal']", ".modal .close",
                    ".modal-close", "button.close"
            };
            for (String sel : selectors) {
                var loc = page.locator(sel);
                if (loc.count() > 0 && loc.first().isVisible()) {
                    loc.first().click();
                    wait(200);
                    return;
                }
            }
            page.keyboard().press("Escape");
            wait(100);
        } catch (Exception e) {
            log.debug("closeModalIfPresent failed: {}", e.getMessage());
        }
    }

    public String getDomHash() {
        try {
            Object res = page.evaluate("""
                () => {
                    const walk = (el) => {
                        if (el.nodeType !== 1) return '';
                        const tag = el.tagName.toLowerCase();
                        const cls = (el.className && typeof el.className === 'string')
                            ? '.' + el.className.split(/\\s+/).filter(Boolean).sort().join('.')
                            : '';
                        const id = el.id ? '#' + el.id : '';
                        let children = '';
                        for (let i = 0; i < el.children.length; i++) children += walk(el.children[i]);
                        return tag + id + cls + '(' + children + ')';
                    };
                    return walk(document.body || document.documentElement);
                }
                """);
            String dom = res != null ? res.toString() : "";
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(dom.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            log.warn("Failed to compute DOM hash: {}", e.getMessage());
            return null;
        }
    }

    //    public void navigate(String url) { page.navigate(url); }
    public void navigate(String url) {
        page.navigate(url, new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
    }

    public void click(String selector) {
        page.click(selector);
    }

    public void doubleClick(String selector) {
        page.dblclick(selector);
    }

    public void hover(String selector) {
        page.hover(selector);
    }

    public void fill(String selector, String text) {
        page.fill(selector, text);
    }

    public void pressKey(String selector, String key) {
        page.press(selector, key);
    }

    public void dragAndDrop(String sourceSelector, String targetSelector) {
        page.dragAndDrop(sourceSelector, targetSelector);
    }

    public void selectOption(String selector, String value) {
        page.selectOption(selector, value);
    }

    public void check(String selector) {
        page.check(selector);
    }

    public void uncheck(String selector) {
        page.uncheck(selector);
    }

    public String inputValue(String selector) {
        return page.inputValue(selector);
    }

    public String textContent(String selector) {
        return page.textContent(selector);
    }

    public String getTitle() {
        return page.title();
    }

    public String getCurrentUrl() {
        return page.url();
    }

    // --- НОВЫЕ МЕТОДЫ ДЛЯ НАВИГАЦИИ И КЛАВИАТУРЫ ---
    public void goBack() {
        page.goBack();
    }

    public void reload() {
        page.reload();
    }

    public void pressRandomKey() {
        String[] keys = {"Enter", "Tab", "Escape", "ArrowDown", "ArrowUp", "ArrowLeft", "ArrowRight"};
        page.keyboard().press(keys[random.nextInt(keys.length)]);
        wait(100);
    }

    public void dragMouse(int startX, int startY, int endX, int endY) {
        page.mouse().move(startX, startY);
        page.mouse().down();
        page.mouse().move(endX, endY, new Mouse.MoveOptions().setSteps(10));
        page.mouse().up();
        wait(200);
    }

    // Обновили метод, добавив черный список
    public List<String> findInteractiveElements(List<String> blacklist) {
        List<String> selectors = new ArrayList<>();
        String notSelector = "";
        if (blacklist != null && !blacklist.isEmpty()) {
            notSelector = blacklist.stream().map(s -> ":not(" + s + ")").collect(Collectors.joining());
        }

        List<Locator> buttons = page.locator("button:visible" + notSelector).all();
        for (int i = 0; i < buttons.size(); i++) selectors.add("button" + notSelector + " >> nth=" + i);

        List<Locator> links = page.locator("a[href]:visible" + notSelector).all();
        for (int i = 0; i < links.size(); i++) selectors.add("a[href]" + notSelector + " >> nth=" + i);

        List<Locator> inputs = page.locator("input:visible" + notSelector + ", textarea:visible" + notSelector).all();
        for (int i = 0; i < inputs.size(); i++)
            selectors.add("input" + notSelector + ", textarea" + notSelector + " >> nth=" + i);

        List<Locator> roleButtons = page.locator("[role='button']:visible" + notSelector).all();
        for (int i = 0; i < roleButtons.size(); i++) selectors.add("[role='button']" + notSelector + " >> nth=" + i);

        return selectors;
    }

    public String getElementType(String selector) {
        return parseSelector(selector).evaluate("el => el.tagName.toLowerCase()").toString();
    }

    public void clickWithForce(String selector) {
        parseSelector(selector).click(new Locator.ClickOptions().setForce(true));
        wait(200);
    }

    public void doubleClickWithForce(String selector) {
        parseSelector(selector).dblclick(new Locator.DblclickOptions().setForce(true));
        wait(200);
    }

    public void type(String selector, String text) {
        parseSelector(selector).fill(text);
        wait(100);
    }

    public void pressEnter() {
        page.keyboard().press("Enter");
        wait(100);
    }

    public void scroll(int deltaX, int deltaY) {
        page.mouse().wheel(deltaX, deltaY);
        wait(100);
    }

    public void waitForLoadState(LoadState state) {
        page.waitForLoadState(state);
    }

    public void clearErrors() {
        pageErrors.clear();
        networkErrors.clear();
    }

    public String generateRandomText() {
        String chars = "abcdefghijklmnopqrstuvwxyz0123456789!@#$%^&*()";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) sb.append(chars.charAt(random.nextInt(chars.length())));
        return sb.toString();
    }

    private Locator parseSelector(String selector) {
        if (selector.contains(">> nth=")) {
            String[] parts = selector.split(" >> nth=");
            int index = Integer.parseInt(parts[1]);
            return page.locator(parts[0]).nth(index);
        }
        return page.locator(selector);
    }

    private void wait(int millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void waitForLoadState(String state) {
        page.waitForLoadState(LoadState.valueOf(state.toUpperCase()));
    }

    public void setExtraHeader(String name, String value) {
        if (context != null) context.setExtraHTTPHeaders(java.util.Map.of(name, value));
    }

    public void setTimeouts(int actionTimeoutMs, int navigationTimeoutMs) {
        this.page.setDefaultTimeout(actionTimeoutMs);
        this.page.setDefaultNavigationTimeout(navigationTimeoutMs);
    }

    public byte[] takeScreenshot(Path path) {
        return page.screenshot(new Page.ScreenshotOptions().setPath(path));
    }

    public byte[] takeScreenshot() {
        return page.screenshot(new Page.ScreenshotOptions().setFullPage(true));
    }

    public void waitForTimeout(int millis) {
        wait(millis);
    }

    public boolean isVisible(String selector) {
        return page.locator(selector).isVisible();
    }

    public void waitForVisible(String selector) {
        page.locator(selector).first().waitFor(new Locator.WaitForOptions()
                .setState(WaitForSelectorState.VISIBLE));
    }

    @Override
    public void close() {
        try {
            if (page != null) page.close();
            if (context != null) context.close();
            if (browser != null) browser.close();
            if (playwright != null) playwright.close();
        } catch (Exception e) {
            log.warn("Error during Playwright cleanup", e);
        }
    }
}