import { mkdir } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { chromium } from 'playwright';

if (existsSync('.env')) process.loadEnvFile('.env');

const baseURL = process.env.PARTS_TEST_URL ?? 'http://127.0.0.1:4199';
const target = 'docs/screenshots/';
const browser = await chromium.launch();
await mkdir(target, { recursive: true });

async function capture(page, filename) {
  await page.evaluate(async () => {
    await document.fonts.ready;
    await Promise.all([...document.images].map(image => image.decode()));
  });
  await page.screenshot({ path: target + filename + '.png', fullPage: true, animations: 'disabled' });
}

async function authenticate(page, language, username, password) {
  await page.goto('/' + language + '/login');
  await page.locator('#username').fill(username);
  await page.locator('#password').fill(password ?? '');
  await page.locator('button[type=submit]').click();
  await page.locator('.stock-table').waitFor();
}

try {
  const desktop = await browser.newPage({ baseURL, viewport: { width: 1440, height: 1040 } });
  await authenticate(desktop, 'en', 'stockroom', process.env.STOCKROOM_PASSWORD);
  await capture(desktop, 'inventory-en');
  await desktop.getByRole('link', { name: 'Sealed ball bearing' }).click();
  await desktop.getByRole('heading', { name: 'Reserve stock' }).waitFor();
  await capture(desktop, 'part-en');

  const mobile = await browser.newPage({ baseURL, viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true });
  await authenticate(mobile, 'tr', 'planner', process.env.PLANNER_PASSWORD);
  await mobile.getByRole('navigation', { name: 'Çalışma alanı' }).getByRole('link', { name: 'Rezervasyonlar' }).click();
  await mobile.getByRole('heading', { name: 'Rezervasyonlar' }).waitFor();
  await capture(mobile, 'reservations-tr-mobile');
} finally {
  await browser.close();
}
