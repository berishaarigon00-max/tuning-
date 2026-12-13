// Baut aus src/ die fertige Einzeldatei dist/werkstatt-idle.html (für Artifact und Android-App).
const fs = require('fs'), path = require('path');
const src = p => fs.readFileSync(path.join(__dirname, '..', 'src', p), 'utf8');
let html = src('game.html')
  .replace('<!--HEAD-->', () => src('parts/head.html').trimEnd())
  .replace('<!--BASECSS-->', () => src('parts/base.css').trimEnd())
  .replace('<!--CAR-->', () => src('parts/car.svg').trimEnd())
  .replace('<!--ENGINE-->', () => src('engine.js').replace("if (typeof module !== 'undefined') module.exports = WI;", '').trimEnd());
fs.mkdirSync(path.join(__dirname, '..', 'dist'), { recursive: true });
fs.writeFileSync(path.join(__dirname, '..', 'dist', 'werkstatt-idle.html'), html);
console.log('dist/werkstatt-idle.html', html.length, 'Bytes');

// App-Variante: Schriften liegen in der App, keine Verbindung zu Google Fonts (Datenschutz, offline spielbar).
const appDir = path.join(__dirname, '..', 'dist', 'app');
fs.mkdirSync(path.join(appDir, 'fonts'), { recursive: true });
const fontDir = path.join(__dirname, '..', 'src', 'fonts');
const face = (fam, file, w) => `@font-face{font-family:'${fam}';font-style:normal;font-weight:${w};font-display:swap;src:url('fonts/${file}') format('woff2');}`;
const faces = [face('Bebas Neue', 'bebas-neue-latin-400-normal.woff2', 400)]
  .concat([400, 500, 600, 700, 800].map(w => face('Inter', `inter-latin-${w}-normal.woff2`, w))).join('\n');
let app = html.replace(/<link rel="preconnect"[^>]*>\s*/g, '').replace(/<link href="https:\/\/fonts\.googleapis\.com[^>]*>/, '<style>' + faces + '</style>');
if (/googleapis|gstatic/.test(app)) throw new Error('App-Variante lädt noch externe Schriften');
fs.writeFileSync(path.join(appDir, 'index.html'), app);
fs.readdirSync(fontDir).forEach(f => fs.copyFileSync(path.join(fontDir, f), path.join(appDir, 'fonts', f)));
console.log('dist/app/index.html', app.length, 'Bytes');
