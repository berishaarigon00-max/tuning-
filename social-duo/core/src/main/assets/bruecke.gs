/**
 * Datenbrücke – kostenloses Google-Skript für die Apps „Datenbrücke“ und „Postplaner“.
 * 1. Schreibt deine Social-Zahlen in eine Google-Tabelle (Quelle für Looker Studio).
 * 2. Stellt Bilder/Videos kurz öffentlich bereit, damit Instagram und Threads sie laden können
 *    (Ordner „Brücke-Medien“ in deinem Google Drive, wird automatisch aufgeräumt).
 * Läuft in DEINEM Google-Konto. Niemand außer dir kennt den Schlüssel.
 */
const KEY = '__KEY__';

function doGet() {
  return ContentService.createTextOutput('Datenbrücke läuft. Diese Adresse in die App einfügen.');
}

function doPost(e) {
  let req;
  try { req = JSON.parse(e.postData.contents); } catch (err) { return out({ ok: false, error: 'Ungültige Anfrage' }); }
  if (req.key !== KEY) return out({ ok: false, error: 'Falscher Schlüssel' });
  try {
    if (req.action === 'ping') return out({ ok: true, sheet: book().getUrl() });
    if (req.action === 'rows') return out(rows(req));
    if (req.action === 'upload') return out(upload(req));
    if (req.action === 'delete') { try { DriveApp.getFileById(req.id).setTrashed(true); } catch (x) {} return out({ ok: true }); }
    return out({ ok: false, error: 'Unbekannte Aktion' });
  } catch (err) {
    return out({ ok: false, error: String(err) });
  }
}

function out(o) {
  return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON);
}

function book() {
  const p = PropertiesService.getScriptProperties();
  const id = p.getProperty('SHEET');
  if (id) { try { return SpreadsheetApp.openById(id); } catch (x) {} }
  const s = SpreadsheetApp.create('Datenbrücke – Social-Zahlen');
  p.setProperty('SHEET', s.getId());
  return s;
}

/** Zeilen einfügen oder ersetzen. Die ersten „keys“ Spalten bilden den Schlüssel. */
function rows(req) {
  const lock = LockService.getScriptLock(); lock.waitLock(30000);
  try {
    const s = book();
    let sh = s.getSheetByName(req.sheet);
    if (!sh) {
      sh = s.insertSheet(req.sheet);
      const def = s.getSheetByName('Tabellenblatt1') || s.getSheetByName('Sheet1');
      if (def && def.getLastRow() === 0 && s.getSheets().length > 1) s.deleteSheet(def);
    }
    const w = req.header.length, k = req.keys || 1;
    sh.getRange(1, 1, 1, w).setValues([req.header]).setFontWeight('bold');
    sh.setFrozenRows(1);
    sh.getRange(1, 1, sh.getMaxRows(), k).setNumberFormat('@');   // Schlüssel als Text (Datum JJJJ-MM-TT)
    const n = Math.max(0, sh.getLastRow() - 1);
    const data = n > 0 ? sh.getRange(2, 1, n, w).getValues() : [];
    const index = {};
    data.forEach(function (r, i) { index[r.slice(0, k).map(String).join('|')] = i; });
    let added = 0, updated = 0;
    req.rows.forEach(function (r) {
      const key = r.slice(0, k).map(String).join('|');
      if (key in index) { data[index[key]] = r; updated++; }
      else { index[key] = data.length; data.push(r); added++; }
    });
    if (data.length) sh.getRange(2, 1, data.length, w).setValues(data);
    return { ok: true, added: added, updated: updated, sheet: s.getUrl(), gid: sh.getSheetId() };
  } finally { lock.releaseLock(); }
}

function folder() {
  const it = DriveApp.getFoldersByName('Brücke-Medien');
  return it.hasNext() ? it.next() : DriveApp.createFolder('Brücke-Medien');
}

/** Datei öffentlich (nur mit Link) bereitstellen; Dateien älter als 1 Tag werden gelöscht. */
function upload(req) {
  const dir = folder();
  const old = dir.getFiles(), limit = Date.now() - 86400000;
  while (old.hasNext()) { const f = old.next(); if (f.getDateCreated().getTime() < limit) f.setTrashed(true); }
  const blob = Utilities.newBlob(Utilities.base64Decode(req.data), req.mime, req.name);
  const f = dir.createFile(blob);
  f.setSharing(DriveApp.Access.ANYONE_WITH_LINK, DriveApp.Permission.VIEW);
  const id = f.getId();
  const url = req.mime.indexOf('image') === 0
    ? 'https://lh3.googleusercontent.com/d/' + id + '=w2160'
    : 'https://drive.usercontent.google.com/download?id=' + id + '&export=download&confirm=t';
  return { ok: true, id: id, url: url };
}
