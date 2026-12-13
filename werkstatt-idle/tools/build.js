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
