// Balancing-Simulation: spielt Werkstatt-Idle mit denselben Formeln (src/engine.js) über viele Tage durch.
// Spielermodell: 3 Sitzungen am Tag à SESSION_MIN Minuten, dazwischen offline (gedeckelt durch das Offline-Limit).
// Aufruf: node tools/sim.js [Tage] [Sitzungsminuten] [zahlend:0|1]
if (process.env.BAL) global.WI_BAL_OVERRIDE = JSON.parse(process.env.BAL);
const WI = require('../src/engine.js');
const DAYS = +process.argv[2] || 400;
const SESSION_MIN = +process.argv[3] || 20;
const PAYER = +process.argv[4] || 0;          // 1 = kauft ab und zu Diamanten (20 € im Monat)
const SESSIONS = [8, 13, 20];
const NOAUTO = !!process.env.NOAUTO, NODIAM = !!process.env.NODIAM;   // ohne Druckluft-Schrauber / ohne Diamanten auszugeben                 // Uhrzeiten
const STEP = 10;                              // Sekunden je Simulationsschritt in Sitzungen
const CLICKS_PER_SEC = 3, CLICK_MIN = 5;      // in den ersten Minuten jeder Sitzung wird geklickt

let s = WI.fresh(0); let t = 0;
const firstGen = {}; const log = [];
let nextWrench = 0, nextJob = 0;

function bestBuy() {
  const p = Math.max(WI.baseProd(s), 1e-9);
  let best = null, bestScore = Infinity;
  for (let i = 0; i < WI.GENERATORS.length; i++) {
    const g = WI.GENERATORS[i];
    if (i > 0 && s.owned[WI.GENERATORS[i - 1].id] === 0 && s.owned[g.id] === 0) break; // nur nächste Stufe freischalten
    const c = WI.genUnitCost(s, g, s.owned[g.id]);
    const d = WI.genEach(s, i);
    const score = c / d + c / p;
    if (score < bestScore) { bestScore = score; best = { kind: 'gen', i, c }; }
  }
  for (const u of WI.upgradesAvailable(s)) {
    const g = WI.GENERATORS[u.gen];
    const d = WI.genEach(s, u.gen) * s.owned[g.id];
    if (d <= 0) continue;
    const score = u.cost / d + u.cost / p;
    if (score < bestScore) { bestScore = score; best = { kind: 'upg', u, c: u.cost }; }
  }
  return best;
}
function spend() {
  for (let n = 0; n < 5000; n++) {
    const b = bestBuy(); if (!b || b.c > s.money) break;
    if (b.kind === 'gen') { WI.buyGen(s, b.i, 1); const id = WI.GENERATORS[b.i].id; if (!(id in firstGen)) firstGen[id] = t / 86400; }
    else WI.buyUpgrade(s, b.u);
  }
  for (const tool of WI.TOOLS) if (WI.toolCostQty(s, tool, 1) < s.money * 0.02) WI.buyTool(s, tool, 1);
}
function talents() {
  for (let n = 0; n < 100; n++) {
    let best = null;
    for (const ta of WI.TALENTS) { if (NOAUTO && ta.id === 'autoklick') continue; const c = WI.talentCost(s, ta); if (c !== null && c <= WI.mbFree(s) && (!best || c < best.c)) best = { ta, c }; }
    if (!best) break; WI.buyTalent(s, best.ta);
  }
}
function diamonds() {
  if (NODIAM) return;
  for (let n = 0; n < 20; n++) {
    const off = WI.DIAMOND_ITEMS.find(x => x.id === 'offline'), perm = WI.DIAMOND_ITEMS.find(x => x.id === 'perm');
    const po = WI.diamondPrice(s, off);
    if (po !== null && s.diamonds >= po) { s.diamonds -= po; s.offlineCount++; continue; }
    const pp = WI.diamondPrice(s, perm);
    if (s.diamonds >= pp) { s.diamonds -= pp; s.permCount++; continue; }
    break;
  }
}
function maybePrestige() {
  const gain = WI.prestigeGain(s);
  if (gain >= Math.max(3, s.mbEarned)) { WI.prestige(s); talents(); }
}
function offline(sec) {
  const cap = WI.offlineCapSec(s);
  WI.earn(s, WI.baseProd(s) * Math.min(sec, cap));
  t += sec;
}
function session(min) {
  const end = t + min * 60; const start = t;
  if (nextWrench < t) nextWrench = t + WI.wrenchDelay(s) / 1000;
  if (nextJob < t) nextJob = t + WI.jobDelay(s) / 1000;
  while (t < end) {
    const now = t * 1000;
    let gain = WI.prod(s, now) * STEP;
    const clicks = (t - start < CLICK_MIN * 60 ? CLICKS_PER_SEC : 0) + WI.lvl(s, 'autoklick');
    gain += WI.click(s, now) * clicks * STEP;
    s.totalClicks += clicks * STEP;
    WI.earn(s, gain);
    if (t >= nextWrench) {                    // 80 % gefangen
      if (Math.random() < 0.8) {
        s.wrenchClicks++;
        if (Math.random() < 0.5) s.frenzyUntil = now + 30000;
        else WI.earn(s, Math.max(WI.baseProd(s) * 60, Math.min(s.money * 0.15, WI.baseProd(s) * 900)));
      }
      nextWrench = t + WI.wrenchDelay(s) / 1000;
    }
    if (t >= nextJob) { WI.earn(s, WI.jobReward(s, 60 + Math.random() * 180)); s.jobsDone++; nextJob = t + WI.jobDelay(s) / 1000; }
    if (Math.floor(t) % 60 < STEP) spend();
    t += STEP;
  }
  spend();
  WI.checkAch(s);
}

let lastDayLogged = -1;
for (let day = 0; day < DAYS; day++) {
  s.daysPlayed++;
  s.diamonds += WI.DAILY[(s.daysPlayed - 1) % 7];
  if (PAYER && day % 30 === 0) s.diamonds += 2500;
  for (let k = 0; k < SESSIONS.length; k++) {
    const target = day * 86400 + SESSIONS[k] * 3600;
    if (t < target) offline(target - t);
    maybePrestige(); diamonds(); spend();
    session(SESSION_MIN);
  }
  if ([1, 2, 3, 7, 14, 30, 60, 90, 120, 180, 240, 300, 365, 400, 500, 600, 730].includes(day + 1) || day === DAYS - 1) {
    const top = WI.GENERATORS.filter(g => s.owned[g.id] > 0).pop();
    log.push(`Tag ${String(day + 1).padStart(3)}: verdient ${s.totalEarned.toExponential(2).padStart(9)}  Prod ${WI.baseProd(s).toExponential(2).padStart(9)}/s  ` +
      `Meisterbriefe ${String(s.mbEarned).padStart(8)} (${s.prestigeCount}x)  Top: ${(top ? top.name : '-').padEnd(28)} Erfolge ${WI.achCount(s)}/${WI.ACH.length}  Upgr ${s.upgradesBought}`);
  }
}
console.log(log.join('\n'));
console.log('\nErster Kauf je Ausbau (Tag):');
console.log(WI.GENERATORS.map((g, i) => `${String(i + 1).padStart(2)} ${g.name.padEnd(30)} ${g.id in firstGen ? firstGen[g.id].toFixed(1) : '—'}`).join('\n'));
console.log('Alle Ausbauten:', WI.GENERATORS.every(g => g.id in firstGen) ? 'Tag ' + firstGen.singularitaet.toFixed(0) : 'nicht erreicht');
console.log('\nFehlende Erfolge:', WI.ACH.filter(x => !s.ach[x.id]).map(x => x.name).join(', '));
