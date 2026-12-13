// Browser-Test: lädt das Spiel, klickt, kauft, öffnet alle Tabs, simuliert einen Kauf, macht Screenshots.
const { chromium } = require('playwright');
const path = require('path');
(async () => {
  const out = process.argv[2] || 'shots';
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 1 });
  let page = await ctx.newPage();
  const errors = [];
  const wire = p => {
    p.on('pageerror', e => errors.push('pageerror: ' + e.message));
    p.on('console', m => { if (m.type() === 'error' && !/ERR_FAILED|fonts/.test(m.text())) errors.push('console: ' + m.text()); });
  };
  wire(page);
  await ctx.route('**/fonts.googleapis.com/**', r => r.abort());
  await ctx.route('**/fonts.gstatic.com/**', r => r.abort());
  await page.goto('file://' + path.resolve('dist/werkstatt-idle.html'));
  await page.waitForTimeout(500);
  for (let i = 0; i < 60; i++) await page.click('#clickZone', { position: { x: 180, y: 120 } });
  await page.waitForTimeout(1200);
  const btns = await page.$$('#genList .buy-btn:not([disabled])');
  if (btns.length) await btns[0].click();
  const tools = await page.$$('#toolList .buy-btn:not([disabled])');
  if (tools.length) await tools[0].click();
  await page.waitForTimeout(1200);
  const st = await page.evaluate(() => JSON.parse(localStorage.getItem('werkstatt-idle-save-v3') || '{}'));
  console.log('Klicks', st.totalClicks, 'Geld', Math.round(st.money), 'Azubis', st.owned && st.owned.azubi, 'Schraubenzieher', st.owned && st.owned.tools1, 'Diamanten', st.diamonds);
  await page.screenshot({ path: `${out}/1-werkstatt.png`, fullPage: true });
  // Fortgeschrittenen Spielstand laden, um alle Bereiche gefüllt zu sehen
  const adv = await page.evaluate(() => JSON.parse(localStorage.getItem('werkstatt-idle-save-v3')));
  adv.money = 5e13; adv.totalEarned = 4e15; adv.runEarned = 4e15; adv.mbEarned = 40; adv.diamonds = 520;
  ['azubi','mechaniker','meister','huebuehne','lack','filiale','kette','tuning','konzern','imperium'].forEach((id, i) => adv.owned[id] = Math.max(1, 120 - i * 11));
  adv.lastSeen = Date.now() - 3 * 3600 * 1000;
  await page.close({ runBeforeUnload: false });
  page = await ctx.newPage(); wire(page);
  await page.addInitScript(j => { if (!sessionStorage.getItem('injected')) { localStorage.setItem('werkstatt-idle-save-v3', j); sessionStorage.setItem('injected', '1'); } }, JSON.stringify(adv));
  await page.goto('file://' + path.resolve('dist/werkstatt-idle.html')); await page.waitForTimeout(800);
  await page.screenshot({ path: `${out}/2-zurueck.png` });
  await page.click('#modalYes'); await page.waitForTimeout(1200);
  await page.screenshot({ path: `${out}/3-fortgeschritten.png`, fullPage: true });
  for (const t of ['meister', 'premium', 'achievements', 'stats']) {
    await page.click(`.main-tabs [data-tab=${t}]`); await page.waitForTimeout(400);
    await page.screenshot({ path: `${out}/4-${t}.png`, fullPage: true });
  }
  await page.click('.main-tabs [data-tab=premium]');
  const d0 = await page.evaluate(() => JSON.parse(localStorage.getItem('werkstatt-idle-save-v3')).diamonds);
  await page.click('#packGrid .pack:first-child button'); await page.waitForTimeout(200);
  await page.click('#modalYes'); await page.waitForTimeout(300);
  await page.click('#diamondList .shop-row:first-child .buy-btn'); await page.waitForTimeout(300);
  const st2 = await page.evaluate(() => JSON.parse(localStorage.getItem('werkstatt-idle-save-v3')));
  console.log('Diamanten vorher', d0, 'nach Testkauf (+100) und Turbo (-30):', st2.diamonds, 'Turbo aktiv:', st2.turboUntil > Date.now());
  await page.click('.main-tabs [data-tab=meister]');
  await page.click('#prestigeBtn'); await page.waitForTimeout(200); await page.click('#modalYes'); await page.waitForTimeout(300);
  const st3 = await page.evaluate(() => JSON.parse(localStorage.getItem('werkstatt-idle-save-v3')));
  console.log('Nach Verkauf: Meisterbriefe', st3.mbEarned, 'Geld', st3.money, 'Azubis', st3.owned.azubi, 'Verkäufe', st3.prestigeCount);
  await page.screenshot({ path: `${out}/5-nach-verkauf.png`, fullPage: true });
  console.log(errors.length ? 'FEHLER:\n' + errors.join('\n') : 'Keine JS-Fehler');
  await browser.close();
})();
