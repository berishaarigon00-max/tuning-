// Testet die App-Variante (dist/app) mit einer nachgebauten Google-Play-Brücke wie in MainActivity.java.
const { chromium } = require('playwright'); const path = require('path');
(async () => {
  const b = await chromium.launch(); const ctx = await b.newContext({ viewport: { width: 390, height: 844 } });
  const errors = []; const ext = [];
  ctx.on('request', r => { if (!r.url().startsWith('file:')) ext.push(r.url()); });
  await ctx.addInitScript(() => {
    window.__log = [];
    window.WerkstattBilling = {
      buy: id => setTimeout(() => window.__log.push(['grant', id, window.werkstattPurchase(id, 'tok-' + id)]), 50),
      prices: () => '{"diamonds_100":"1,09 €","starter_pack":"3,19 €"}',
      restore: () => window.__log.push(['restore'])
    };
  });
  const p = await ctx.newPage(); p.on('pageerror', e => errors.push(e.message));
  await p.goto('file://' + path.resolve('dist/app/index.html')); await p.waitForTimeout(800);
  const fonts = await p.evaluate(async () => { await document.fonts.ready; return [document.fonts.check('16px Inter'), document.fonts.check('16px "Bebas Neue"')]; });
  await p.click('.main-tabs [data-tab=premium]'); await p.waitForTimeout(300);
  const priceTexts = await p.$$eval('#packGrid button', bs => bs.map(x => x.textContent));
  const note = await p.textContent('#billingNote');
  const d0 = await p.evaluate(() => +document.getElementById('diamondChip').textContent.replace(/\D/g, ''));
  await p.click('#packGrid .pack:first-child button'); await p.waitForTimeout(300);
  await p.click('#packGrid .pack.wide button'); await p.waitForTimeout(300);
  const again = await p.evaluate(() => window.werkstattPurchase('diamonds_100', 'tok-diamonds_100'));   // gleiches Token nochmal
  const d1 = await p.evaluate(() => +document.getElementById('diamondChip').textContent.replace(/\D/g, ''));
  const starter = await p.$eval('#packGrid .pack.wide button', x => x.textContent);
  // Zurücksetzen mit falschem Wort darf nichts löschen
  await p.click('.main-tabs [data-tab=stats]'); await p.click('#resetAllBtn'); await p.waitForTimeout(200);
  const warn = await p.textContent('#modalText');
  await p.fill('#resetWord', 'nein'); await p.click('#modalYes'); await p.waitForTimeout(300);
  const d2 = await p.evaluate(() => +document.getElementById('diamondChip').textContent.replace(/\D/g, ''));
  await p.screenshot({ path: process.argv[2] + '/app-reset.png' });
  console.log({ fonts, priceTexts, note, d0, d1, gutschriftDoppelt: again, starter, warnungKaeufe: /gekaufte Diamanten/.test(warn), nachFalschemWort: d2, log: await p.evaluate(() => window.__log), externeAnfragen: ext, errors });
  await b.close();
})();
