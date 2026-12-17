/* Werkstatt-Idle – Spielmechanik ohne Oberfläche.
   Alles hier ist reine Rechnung auf dem Spielstand `s` mit einer Zeit `now` (ms),
   damit dieselben Formeln im Spiel und in der Balancing-Simulation (tools/sim.js) laufen. */
var WI = (function () {
  'use strict';

  // ---------- Ausbauten (Generatoren) ----------
  var GEN_LIST = [
    ['azubi', 'Azubi', '🧑‍🔧'], ['mechaniker', 'Mechaniker', '👨‍🔧'], ['meister', 'Meister-Mechaniker', '🏅'],
    ['huebuehne', 'Zweite Hebebühne', '🚗'], ['lack', 'Lackierkabine', '🎨'], ['filiale', 'Autohaus-Filiale', '🏢'],
    ['kette', 'Werkstattkette', '🌍'], ['tuning', 'Tuning-Studio', '🏎️'], ['konzern', 'Werkstatt-Konzern', '🏭'],
    ['imperium', 'Werkstatt-Imperium', '👑'], ['portal', 'Ersatzteil-Portal', '🌀'], ['zeitmaschine', 'Zeitmaschine', '⏰'],
    ['antimaterie', 'Antimaterie-Turbolader', '⚛️'], ['prisma', 'Lack-Prisma', '🔮'], ['glueck', 'Glücks-Generator', '🍀'],
    ['fraktal', 'Fraktal-Motor', '🌪️'], ['bordcomputer', 'Bordcomputer-Konsole', '💾'], ['multiversum', 'Werkstatt-Multiversum', '🌌'],
    ['kigehirn', 'KI-Gehirn-Werkstatt', '🧠'], ['duselbst', 'Du selbst', '🧍'], ['wurmloch', 'Werkstatt-Wurmloch', '🕳️'],
    ['kosmoschluessel', 'Kosmischer Schraubenschlüssel', '🔧'], ['galaktisch', 'Galaktische Lackiererei', '🌠'],
    ['quanten', 'Quanten-Hebebühne', '🔬'], ['sternenstaub', 'Sternenstaub-Turbine', '✨'],
    ['schwarzesloch', 'Schwarzes-Loch-Presswerk', '⚫'], ['fliessband', 'Multiversum-Fließband', '🏗️'],
    ['ewigkeit', 'Ewigkeits-Ölwechsel', '⏳'], ['allmacht', 'Allmacht-Werkstatt', '👁️'], ['singularitaet', 'Werkstatt-Singularität', '🌟']
  ];
  var BAL = {
    genCost0: 15, genCostRatio: 12.4, genProd0: 0.1, genProdRatio: 5,   // per Simulation abgestimmt: letzte Stufe nach ca. 1 Jahr
    costScale: 1.15,
    milestones: [10, 25, 50, 100, 150, 200, 250, 300, 350, 400, 450, 500],
    upgAt: [1, 5, 25, 50, 100, 150, 200, 250, 300, 400, 500],
    upgCost: [10, 50, 500, 5e4, 5e6, 5e8, 5e10, 5e13, 5e16, 5e20, 5e24],
    mbDivisor: 1e9,            // Meisterbriefe insgesamt = Kubikwurzel(Gesamtverdienst / mbDivisor)
    achBonus: 0.03,            // +3 % je Erfolg
    offlineBaseH: 8
  };
  if (typeof WI_BAL_OVERRIDE !== 'undefined') Object.keys(WI_BAL_OVERRIDE).forEach(function (k) { BAL[k] = WI_BAL_OVERRIDE[k]; });
  var GENERATORS = GEN_LIST.map(function (g, i) {
    return { id: g[0], name: g[1], icon: g[2], i: i,
      baseCost: BAL.genCost0 * Math.pow(BAL.genCostRatio, i),
      production: BAL.genProd0 * Math.pow(BAL.genProdRatio, i) };
  });

  // ---------- Werkzeuge (mehr Geld pro Klick) ----------
  var TOOLS = [
    { id: 'tools1', name: 'Schraubenzieher-Set', baseCost: 20, clickBonus: 1, icon: '🪛' },
    { id: 'tools2', name: 'Schlagschrauber', baseCost: 250, clickBonus: 5, icon: '🔩' },
    { id: 'tools3', name: 'Hydraulikheber', baseCost: 4000, clickBonus: 40, icon: '⚙️' },
    { id: 'tools4', name: 'Profi-Werkzeugwagen', baseCost: 8e4, clickBonus: 400, icon: '🧰' },
    { id: 'tools5', name: 'Diagnosecomputer', baseCost: 2e6, clickBonus: 5000, icon: '💻' },
    { id: 'tools6', name: 'Robotarm', baseCost: 6e7, clickBonus: 8e4, icon: '🤖' },
    { id: 'tools7', name: 'KI-Werkstattassistent', baseCost: 2e9, clickBonus: 1.5e6, icon: '🧠' }
  ];
  var CLICK_PCT_PER_TOOL = 0.002;  // jede Werkzeugart (mind. 1x) bringt +0,2 % der Sekunden-Produktion pro Klick

  // ---------- Tuning-Upgrades (je Ausbau, je x2) ----------
  var UPG_NAMES = ['Grundausstattung', 'Profi-Werkzeug', 'Schulung', 'Spezialwerkzeug', 'Hightech-Ausrüstung',
    'Werksabstimmung', 'Rennsport-Paket', 'Legendäre Technik', 'Mythische Technik', 'Kosmisches Upgrade', 'Ultimatives Upgrade'];
  var UPGRADES = [];
  GENERATORS.forEach(function (g) {
    BAL.upgAt.forEach(function (at, k) {
      UPGRADES.push({ id: 'u_' + g.id + '_' + k, gen: g.i, k: k, at: at, cost: g.baseCost * BAL.upgCost[k],
        name: g.name + ': ' + UPG_NAMES[k], icon: g.icon });
    });
  });
  var UPG_BY_ID = {}; UPGRADES.forEach(function (u) { UPG_BY_ID[u.id] = u; });

  // ---------- Meister-Talente (kosten Meisterbriefe, der Bonus der Briefe bleibt) ----------
  var TALENTS = [
    { id: 'schnellstart', icon: '🚀', name: 'Schnellstart', desc: 'Jede Runde startet mit 10 Azubis und 10 Mechanikern.', cost: [3] },
    { id: 'nachtschicht', icon: '🌙', name: 'Nachtschicht', desc: '+4 Std. Offline-Ertrag je Stufe.', cost: [5, 30, 200, 1500] },
    { id: 'verhandlung', icon: '🤝', name: 'Verhandlungsgeschick', desc: 'Ausbauten je Stufe 3 % billiger.', cost: [10, 60, 400, 3000, 25000] },
    { id: 'stammkunden', icon: '📋', name: 'Stammkunden', desc: 'Aufträge kommen öfter und zahlen je Stufe +100 %.', cost: [8, 80, 800] },
    { id: 'glueck', icon: '🍀', name: 'Glückspilz', desc: 'Goldener Schlüssel je Stufe 25 % öfter.', cost: [15, 150, 1500] },
    { id: 'rostschutz', icon: '🛡️', name: 'Rostschutz', desc: 'Rost-Parasiten je Stufe 30 % seltener.', cost: [12, 300] },
    { id: 'haende', icon: '✋', name: 'Goldene Hände', desc: 'Klicks bringen je Stufe +1 % der Sekunden-Produktion.', cost: [20, 200, 2000, 2e4, 2e5] },
    { id: 'autoklick', icon: '🛠️', name: 'Druckluft-Schrauber', desc: 'Je Stufe 1 automatischer Klick pro Sekunde, solange das Spiel offen ist.', cost: [40, 400, 4000, 4e4, 4e5] },
    { id: 'erbe', icon: '📜', name: 'Werkstatt-Erbe', desc: 'Tuning-Upgrades bleiben beim Verkauf erhalten.', cost: [5e4] },
    { id: 'meisterschule', icon: '🎓', name: 'Meisterschule', desc: 'Jeder Meisterbrief gibt +2 % statt +1 %.', cost: [2e5] },
    { id: 'akademie', icon: '🏛️', name: 'Meister-Akademie', desc: 'Jeder Meisterbrief gibt +3 % statt +2 %.', cost: [5e7] }
  ];
  var TALENT_BY_ID = {}; TALENTS.forEach(function (t) { TALENT_BY_ID[t.id] = t; });

  // ---------- Diamanten-Shop ----------
  var DIAMOND_ITEMS = [
    { id: 'turbo', icon: '⚡', name: 'Turbo x2 für 4 Std.', desc: 'Alle Einnahmen doppelt. Verlängert einen laufenden Turbo.', price: 30 },
    { id: 'instant4', icon: '🕐', name: '4 Std. Ertrag sofort', desc: '', price: 40 },
    { id: 'instant24', icon: '⏩', name: '24 Std. Ertrag sofort', desc: '', price: 150 },
    { id: 'wrench', icon: '🔧', name: 'Goldener Schlüssel jetzt', desc: 'Ruft sofort einen goldenen Schlüssel.', price: 15 },
    { id: 'perm', icon: '💪', name: 'Dauer-Bonus +25 %', desc: 'Für immer, auch nach dem Verkauf. Stapelbar.', price: 250 },
    { id: 'offline', icon: '🌙', name: 'Offline-Limit +4 Std.', desc: 'Für immer. Höchstens 4x.', price: 200 }
  ];
  // Echtgeld-Pakete: IDs müssen später in der Google Play Console genau so angelegt werden.
  var PACKS = [
    { id: 'diamonds_100', diamonds: 100, price: '0,99 €', name: '100 💎' },
    { id: 'diamonds_550', diamonds: 550, price: '4,99 €', name: '550 💎', tag: '+10 %' },
    { id: 'diamonds_1200', diamonds: 1200, price: '9,99 €', name: '1.200 💎', tag: '+20 %' },
    { id: 'diamonds_2500', diamonds: 2500, price: '19,99 €', name: '2.500 💎', tag: '+25 %' },
    { id: 'starter_pack', diamonds: 400, price: '2,99 €', name: 'Starterpaket', once: true,
      desc: '400 💎 und dauerhaft +50 % Einkommen. Nur einmal kaufbar.' }
  ];
  var DAILY = [5, 5, 10, 10, 15, 15, 30];       // Tagesbonus nach Tag der Serie (danach wieder von vorn)
  var ACH_DIAMONDS = 3;

  // ---------- Spielstand ----------
  function fresh(now) {
    var s = { v: 3, money: 0, totalEarned: 0, runEarned: 0, owned: {}, upgrades: {}, ach: {},
      mbEarned: 0, mbSpent: 0, prestigeCount: 0, talents: {}, diamonds: 0, permCount: 0, offlineCount: 0,
      starter: false, starterOffered: false, turboUntil: 0, frenzyUntil: 0, rustAttachedAt: 0, skin: 'default', totalClicks: 0,
      jobsDone: 0, autoClicks: 0, wrenchClicks: 0, rustClicks: 0, upgradesBought: 0, diamondsBought: 0, purchases: {},
      lastSeen: now, startedAt: now, lastLoginDay: '', loginStreak: 0, daysPlayed: 0, bestProd: 0 };
    GENERATORS.forEach(function (g) { s.owned[g.id] = 0; });
    TOOLS.forEach(function (t) { s.owned[t.id] = 0; });
    return s;
  }
  function repair(s, now) {             // fehlende Felder nach Updates ergänzen
    var f = fresh(now);
    Object.keys(f).forEach(function (k) { if (typeof s[k] !== typeof f[k]) s[k] = f[k]; });
    Object.keys(f.owned).forEach(function (k) { if (typeof s.owned[k] !== 'number') s.owned[k] = 0; });
    return s;
  }
  function lvl(s, id) { return s.talents[id] || 0; }

  // ---------- Kosten ----------
  function costMult(s) { return 1 - 0.03 * lvl(s, 'verhandlung'); }
  function genUnitCost(s, g, owned) { return g.baseCost * Math.pow(BAL.costScale, owned) * costMult(s); }
  function genCostQty(s, g, qty) {      // geometrische Reihe
    var o = s.owned[g.id] || 0, r = BAL.costScale;
    return genUnitCost(s, g, o) * (Math.pow(r, qty) - 1) / (r - 1);
  }
  function genMaxQty(s, g) {
    var c = genUnitCost(s, g, s.owned[g.id] || 0), r = BAL.costScale;
    return Math.max(0, Math.floor(Math.log(1 + s.money * (r - 1) / c) / Math.log(r)));
  }
  function toolCostQty(s, t, qty) {
    var o = s.owned[t.id] || 0, r = BAL.costScale;
    return t.baseCost * Math.pow(r, o) * (Math.pow(r, qty) - 1) / (r - 1);
  }
  function toolMaxQty(s, t) {
    var c = t.baseCost * Math.pow(BAL.costScale, s.owned[t.id] || 0), r = BAL.costScale;
    return Math.max(0, Math.floor(Math.log(1 + s.money * (r - 1) / c) / Math.log(r)));
  }

  // ---------- Produktion ----------
  function milestoneCount(owned) { var n = 0; for (var i = 0; i < BAL.milestones.length; i++) if (owned >= BAL.milestones[i]) n++; return n; }
  function nextMilestone(owned) { for (var i = 0; i < BAL.milestones.length; i++) if (owned < BAL.milestones[i]) return BAL.milestones[i]; return null; }
  function upgCount(s, gi) { var n = 0, id = GENERATORS[gi].id; for (var k = 0; k < BAL.upgAt.length; k++) if (s.upgrades['u_' + id + '_' + k]) n++; return n; }
  function genMult(s, gi) { var o = s.owned[GENERATORS[gi].id] || 0; return Math.pow(2, milestoneCount(o) + upgCount(s, gi)); }
  function achCount(s) { return Object.keys(s.ach).length; }
  function mbPct(s) { return lvl(s, 'akademie') ? 0.03 : lvl(s, 'meisterschule') ? 0.02 : 0.01; }
  function permanentMult(s) {           // alles, was dauerhaft gilt (ohne zeitliche Boosts)
    return (1 + BAL.achBonus * achCount(s)) * (1 + mbPct(s) * s.mbEarned) * (1 + 0.25 * s.permCount) * (s.starter ? 1.5 : 1);
  }
  function boostMult(s, now) { return (now < s.turboUntil ? 2 : 1) * (now < s.frenzyUntil ? 7 : 1); }
  function baseProd(s) {
    var sum = 0;
    for (var i = 0; i < GENERATORS.length; i++) { var g = GENERATORS[i], o = s.owned[g.id] || 0; if (o) sum += g.production * o * genMult(s, i); }
    return sum * permanentMult(s);
  }
  function prod(s, now) { var p = baseProd(s) * boostMult(s, now); return s.rustAttachedAt ? p * 0.85 : p; }
  function genEach(s, gi) { return GENERATORS[gi].production * genMult(s, gi) * permanentMult(s); }
  function toolTypes(s) { var n = 0; TOOLS.forEach(function (t) { if (s.owned[t.id]) n++; }); return n; }
  function click(s, now) {
    var flat = 1; TOOLS.forEach(function (t) { flat += t.clickBonus * (s.owned[t.id] || 0); });
    var pct = CLICK_PCT_PER_TOOL * toolTypes(s) + 0.01 * lvl(s, 'haende');
    return (flat * permanentMult(s) + baseProd(s) * pct) * boostMult(s, now);
  }

  function earn(s, x) { s.money += x; s.totalEarned += x; s.runEarned += x; }

  // ---------- Kaufen ----------
  function buyGen(s, gi, qty) {
    var g = GENERATORS[gi]; if (qty <= 0) return false;
    var c = genCostQty(s, g, qty); if (s.money < c) return false;
    s.money -= c; s.owned[g.id] += qty; return true;
  }
  function buyTool(s, t, qty) {
    if (qty <= 0) return false; var c = toolCostQty(s, t, qty); if (s.money < c) return false;
    s.money -= c; s.owned[t.id] += qty; return true;
  }
  function upgradesAvailable(s) {
    return UPGRADES.filter(function (u) { return !s.upgrades[u.id] && (s.owned[GENERATORS[u.gen].id] || 0) >= u.at; })
      .sort(function (a, b) { return a.cost - b.cost; });
  }
  function buyUpgrade(s, u) {
    if (s.upgrades[u.id] || s.money < u.cost || (s.owned[GENERATORS[u.gen].id] || 0) < u.at) return false;
    s.money -= u.cost; s.upgrades[u.id] = true; s.upgradesBought++; return true;
  }

  // ---------- Meisterbriefe ----------
  function mbFor(total) { return Math.floor(Math.cbrt(total / BAL.mbDivisor)); }
  function prestigeGain(s) { return Math.max(0, mbFor(s.totalEarned) - s.mbEarned); }
  function moneyForNextMb(s) { var n = Math.max(mbFor(s.totalEarned), s.mbEarned) + 1; return Math.max(0, Math.pow(n, 3) * BAL.mbDivisor - s.totalEarned); }
  function prestige(s) {
    var gain = prestigeGain(s); if (gain < 1) return 0;
    s.mbEarned += gain; s.prestigeCount++; s.money = 0; s.runEarned = 0;
    GENERATORS.forEach(function (g) { s.owned[g.id] = 0; });
    TOOLS.forEach(function (t) { s.owned[t.id] = 0; });
    if (!lvl(s, 'erbe')) s.upgrades = {};
    if (lvl(s, 'schnellstart')) { s.owned.azubi = 10; s.owned.mechaniker = 10; }
    return gain;
  }
  function mbFree(s) { return s.mbEarned - s.mbSpent; }
  function talentCost(s, t) { var l = lvl(s, t.id); return l < t.cost.length ? t.cost[l] : null; }
  function buyTalent(s, t) {
    var c = talentCost(s, t); if (c === null || mbFree(s) < c) return false;
    s.mbSpent += c; s.talents[t.id] = lvl(s, t.id) + 1;
    if (t.id === 'schnellstart') { s.owned.azubi = Math.max(s.owned.azubi, 10); s.owned.mechaniker = Math.max(s.owned.mechaniker, 10); }
    return true;
  }

  // ---------- Zeit, Ereignisse ----------
  function offlineCapSec(s) { return (BAL.offlineBaseH + 4 * lvl(s, 'nachtschicht') + 4 * s.offlineCount) * 3600; }
  function wrenchDelay(s) { return (30 + Math.random() * 60) * 1000 / (1 + 0.25 * lvl(s, 'glueck')); }
  function rustDelay(s) { return (120 + Math.random() * 120) * 1000 / Math.pow(0.7, lvl(s, 'rostschutz')); }
  function jobDelay(s) { return (90 + Math.random() * 120) * 1000 / (1 + 0.3 * lvl(s, 'stammkunden')); }
  function jobReward(s, secs) { return Math.max(50, baseProd(s) * secs * (1 + lvl(s, 'stammkunden'))); }
  function diamondPrice(s, item) {
    if (item.id === 'perm') return Math.round(item.price * Math.pow(1.6, s.permCount));
    if (item.id === 'offline') return s.offlineCount >= 4 ? null : Math.round(item.price * Math.pow(2, s.offlineCount));
    return item.price;
  }

  // ---------- Erfolge ----------
  var ACH = [];
  function a(id, name, desc, check) { ACH.push({ id: id, name: name, desc: desc, check: check }); }
  var EARN = [[10, 'Erste Reparatur'], [1e3, 'Kleines Geschäft'], [1e5, 'Laufender Betrieb'], [1e6, 'Werkstatt-Millionär'],
    [1e8, 'Autoimperium'], [1e9, 'Werkstatt-Dynastie'], [1e11, 'Autoimperium XXL'], [1e12, 'Legende der Branche'],
    [1e15, 'Wirtschaftswunder'], [1e18, 'Jenseits der Vorstellung'], [1e21, 'Galaktischer Konzern'], [1e24, 'Quadrillionär'],
    [1e27, 'Kosmisches Kapital'], [1e30, 'Unendliche Werkstatt'], [1e33, 'Zahlen ohne Namen'], [1e36, 'Werkstatt-Gott']];
  EARN.forEach(function (e) { a('earn_' + e[0], e[1], fmtShort(e[0]) + ' € insgesamt verdient', function (s) { return s.totalEarned >= e[0]; }); });
  [[1, 'Erster Handgriff'], [100, 'Fleißige Hände'], [1000, 'Schwielen garantiert'], [10000, 'Dauerschrauber'],
    [100000, 'Klick-Maschine'], [1000000, 'Karpaltunnel-Champion']].forEach(function (c) {
    a('click_' + c[0], c[1], fmtShort(c[0]) + ' Klicks', function (s) { return s.totalClicks >= c[0]; });
  });
  [0, 4, 9, 14, 19, 24, 29].forEach(function (gi) {
    var g = GENERATORS[gi];
    a('gen_' + g.id, g.name + ' eröffnet', 'Erstes Mal ' + g.name + ' gekauft', function (s) { return (s.owned[g.id] || 0) > 0; });
  });
  a('hire_all', 'Volles Haus', 'Jeden Ausbau mindestens einmal besitzen', function (s) { return GENERATORS.every(function (g) { return s.owned[g.id] > 0; }); });
  [[10, 'Zehnerpack'], [50, 'Halbes Hundert'], [100, 'Hundertschaft'], [200, 'Zweihundert'], [300, 'Dreihundert'], [500, 'Fünfhundert']].forEach(function (c) {
    a('own_' + c[0], c[1], c[0] + 'x vom gleichen Ausbau besitzen', function (s) { return GENERATORS.some(function (g) { return s.owned[g.id] >= c[0]; }); });
  });
  [[1, 'Erstes Tuning'], [25, 'Tuning-Fan'], [100, 'Tuning-Profi'], [200, 'Tuning-Legende'], [330, 'Alles getunt']].forEach(function (c) {
    a('upg_' + c[0], c[1], c[0] + ' Tuning-Upgrades gekauft', function (s) { return s.upgradesBought >= c[0]; });
  });
  [[1, 'Neuanfang'], [5, 'Seriengründer'], [10, 'Wiederholungstäter'], [20, 'Verkaufsprofi'], [30, 'Halbes Meisterstück'], [40, 'Werkstatt-Großmeister']].forEach(function (c) {
    a('prestige_' + c[0], c[1], c[0] + 'x Werkstatt verkauft', function (s) { return s.prestigeCount >= c[0]; });
  });
  [[10, 'Geselle'], [100, 'Meister'], [1000, 'Obermeister'], [1e4, 'Innungsmeister'], [1e5, 'Großmeister'], [1e6, 'Meister aller Klassen']].forEach(function (c) {
    a('mb_' + c[0], c[1], fmtShort(c[0]) + ' Meisterbriefe gesammelt', function (s) { return s.mbEarned >= c[0]; });
  });
  [[1, 'Erster Kunde'], [10, 'Zufriedene Kunden'], [100, 'Stammwerkstatt'], [500, 'Ausgebucht'], [2000, 'Warteliste']].forEach(function (c) {
    a('job_' + c[0], c[1], c[0] + ' Aufträge erledigt', function (s) { return s.jobsDone >= c[0]; });
  });
  [[1, 'Glücksgriff'], [25, 'Goldsucher'], [250, 'Goldene Zeiten'], [1000, 'Midas']].forEach(function (c) {
    a('wrench_' + c[0], c[1], c[0] + ' goldene Schlüssel gefangen', function (s) { return s.wrenchClicks >= c[0]; });
  });
  [[1, 'Rostbekämpfer'], [50, 'Rostschutz-Profi'], [300, 'Rostfrei']].forEach(function (c) {
    a('rust_' + c[0], c[1], c[0] + ' Rost-Parasiten entfernt', function (s) { return s.rustClicks >= c[0]; });
  });
  [[7, 'Eine Woche dabei'], [30, 'Ein Monat dabei'], [100, '100 Tage Werkstatt'], [200, '200 Tage Werkstatt'], [365, 'Ein Jahr Werkstatt']].forEach(function (c) {
    a('days_' + c[0], c[1], 'An ' + c[0] + ' Tagen gespielt', function (s) { return s.daysPlayed >= c[0]; });
  });
  a('talent_all', 'Alle Talente', 'Jedes Meister-Talent auf höchster Stufe', function (s) { return TALENTS.every(function (t) { return lvl(s, t.id) >= t.cost.length; }); });

  function checkAch(s) {
    var neu = [];
    for (var i = 0; i < ACH.length; i++) { var x = ACH[i]; if (!s.ach[x.id] && x.check(s)) { s.ach[x.id] = true; s.diamonds += ACH_DIAMONDS; neu.push(x); } }
    return neu;
  }

  function fmtShort(v) {
    var u = [[1e36, 'Sextill.'], [1e33, 'Quintd.'], [1e30, 'Quintill.'], [1e27, 'Quadrd.'], [1e24, 'Quadrill.'], [1e21, 'Trd.'], [1e18, 'Trill.'], [1e15, 'Brd.'], [1e12, 'Bio.'], [1e9, 'Mrd.'], [1e6, 'Mio.']];
    for (var i = 0; i < u.length; i++) if (v >= u[i][0]) return (v / u[i][0]) + ' ' + u[i][1];
    return v.toLocaleString('de-DE');
  }

  return { BAL: BAL, GENERATORS: GENERATORS, TOOLS: TOOLS, UPGRADES: UPGRADES, UPG_BY_ID: UPG_BY_ID, TALENTS: TALENTS, TALENT_BY_ID: TALENT_BY_ID,
    DIAMOND_ITEMS: DIAMOND_ITEMS, PACKS: PACKS, DAILY: DAILY, ACH: ACH,
    fresh: fresh, repair: repair, lvl: lvl, genUnitCost: genUnitCost, genCostQty: genCostQty, genMaxQty: genMaxQty, toolCostQty: toolCostQty, toolMaxQty: toolMaxQty,
    milestoneCount: milestoneCount, nextMilestone: nextMilestone, genMult: genMult, genEach: genEach, permanentMult: permanentMult, boostMult: boostMult,
    baseProd: baseProd, prod: prod, click: click, earn: earn, buyGen: buyGen, buyTool: buyTool, upgradesAvailable: upgradesAvailable, buyUpgrade: buyUpgrade,
    mbFor: mbFor, prestigeGain: prestigeGain, moneyForNextMb: moneyForNextMb, prestige: prestige, mbFree: mbFree, mbPct: mbPct,
    talentCost: talentCost, buyTalent: buyTalent, offlineCapSec: offlineCapSec, wrenchDelay: wrenchDelay, rustDelay: rustDelay,
    jobDelay: jobDelay, jobReward: jobReward, diamondPrice: diamondPrice, checkAch: checkAch, achCount: achCount, toolTypes: toolTypes };
})();
if (typeof module !== 'undefined') module.exports = WI;
