import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';

async function signIn(page, username) {
  await page.goto('/en/login');
  await page.getByLabel('Username').fill(username);
  const password = username === 'stockroom' ? process.env.STOCKROOM_PASSWORD : process.env.PLANNER_PASSWORD;
  await page.getByLabel('Password').fill(password ?? '');
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Inventory overview' })).toBeVisible();
}

test('inventory keyboard navigation, WCAG checks and server-side search', async ({ page }) => {
  await signIn(page, 'planner');
  await page.reload();
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Skip to main content' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('main')).toBeFocused();
  await expect(page).toHaveURL(/\/en#main$/);
  const result = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze();
  expect(result.violations).toEqual([]);

  await page.getByRole('searchbox', { name: 'Search parts' }).fill('M12');
  await page.getByLabel('Category').selectOption('electrical');
  await page.getByRole('button', { name: 'Apply filters' }).click();
  await expect(page.getByRole('link', { name: 'M12 proximity sensor' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Sealed ball bearing' })).toHaveCount(0);
});

test('Turkish mobile preserves filters and enforces staff permissions and CSRF', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await signIn(page, 'planner');
  await page.getByLabel('Category').selectOption('electrical');
  await page.getByRole('button', { name: 'Apply filters' }).click();
  await page.getByRole('link', { name: 'TR (Türkçe)' }).click();
  await expect(page).toHaveURL(/\/tr\?q=&category=electrical$/);
  await expect(page.locator('html')).toHaveAttribute('lang', 'tr');
  await expect(page.getByRole('heading', { name: 'Envanter özeti' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'M12 yaklaşım sensörü' })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
  expect((await page.request.get('/tr/catalog/new')).status()).toBe(403);
  const noCsrf = await page.request.post('/tr/parts/1/reserve', {
    form: { requestId: '123', job: 'WO-TEST', quantity: '1', duration: '30' },
  });
  expect(noCsrf.status()).toBe(403);
});

test('stockroom creates and issues stock while planner reserves and releases units', async ({ browser, baseURL }) => {
  const stockroom = await browser.newPage({ baseURL });
  const planner = await browser.newPage({ baseURL });
  const suffix = Date.now().toString();
  const name = 'Browser test bearing ' + suffix;
  const issueJob = 'WO-ISSUE-' + suffix;
  const releaseJob = 'WO-RELEASE-' + suffix;
  try {
    await signIn(stockroom, 'stockroom');
    await stockroom.getByRole('navigation', { name: 'Workspace' }).getByRole('link', { name: 'Add part' }).click();
    await stockroom.getByLabel('SKU').fill('BROWSER-' + suffix);
    await stockroom.getByLabel('Bin').fill('T-01');
    await stockroom.getByLabel('English part name').fill(name);
    await stockroom.getByLabel('Turkish part name').fill('Test rulmanı ' + suffix);
    await stockroom.getByLabel('Starting stock').fill('5');
    await stockroom.getByRole('button', { name: 'Create part' }).click();
    await expect(stockroom.getByRole('status')).toHaveText('Part added to the catalog.');
    await stockroom.getByRole('link', { name, exact: true }).click();
    const partUrl = stockroom.url();

    const restock = stockroom.getByRole('form', { name: 'Add stock' });
    await restock.getByLabel('Quantity').fill('2');
    await restock.getByRole('button', { name: 'Add stock' }).click();
    await expect(stockroom.getByTestId('available-units')).toHaveText('7');

    await signIn(planner, 'planner');
    await planner.goto(partUrl);
    async function reserve(job, quantity) {
      const form = planner.getByRole('form', { name: 'Reserve stock' });
      await form.getByLabel('Work order').fill(job);
      await form.getByLabel('Quantity').fill(quantity);
      await form.getByRole('button', { name: 'Reserve stock' }).click();
      await expect(planner.getByRole('status')).toHaveText('Stock reserved for the work order.');
    }
    await reserve(issueJob, '3');
    const issuedPlannerRow = planner.getByRole('listitem').filter({ hasText: issueJob });
    await expect(issuedPlannerRow.getByRole('button', { name: 'Issue parts' })).toHaveCount(0);

    await stockroom.getByRole('link', { name: 'Reservations', exact: true }).click();
    const issued = stockroom.getByRole('listitem').filter({ hasText: issueJob });
    await issued.getByRole('button', { name: 'Issue parts' }).click();
    await expect(issued.getByText('Issued', { exact: true })).toBeVisible();
    await planner.goto(partUrl);
    await expect(planner.getByTestId('available-units')).toHaveText('4');

    await reserve(releaseJob, '1');
    const released = planner.getByRole('listitem').filter({ hasText: releaseJob });
    await released.getByRole('button', { name: 'Release hold' }).click();
    await expect(released.getByText('Released', { exact: true })).toBeVisible();
    await planner.goto(partUrl);
    await expect(planner.getByTestId('available-units')).toHaveText('4');
  } finally {
    await Promise.all([stockroom.close(), planner.close()]);
  }
});
