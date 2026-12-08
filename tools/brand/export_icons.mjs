// Draws Bindery's Eclipse icons and overlays (docs/spec/04-icons.md) as SVG, light and dark, into
// docs/brand/icons, and renders each to PNG at 1x and 2x into com.humanfactor.bindery.ui/icons.
// Usage, from the repository root: node tools/brand/export_icons.mjs
// Colors and the one-orange-element rule: docs/brand/USAGE.md.
import { createRequire } from 'node:module';
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

// require() finds a globally installed Playwright, which an ES import does not.
const { chromium } = createRequire(import.meta.url)('playwright');

const THEMES = {
  light: { ink: '#16213A', thread: '#C2410C', paper: '#FFFFFF' },
  dark: { ink: '#F4F5F7', thread: '#FB923C', paper: '#2B2B2B' },
};

// Each icon: size [width, height] in px at 1x, and body(colors) giving the SVG content.
const ICONS = {
  // Engine icon: a page with a folded corner, angle brackets in the thread color.
  xmi: {
    size: [16, 16], title: 'XMI engine',
    body: c => `<g fill="none" stroke-linejoin="round" stroke-linecap="round">
      <path d="M3.5 1.5h6l3 3v10h-9z" stroke="${c.ink}"/>
      <path d="M9.5 1.5v3h3" stroke="${c.ink}"/>
      <path d="M6.5 7.5l-2 2 2 2M9.5 7.5l2 2-2 2" stroke="${c.thread}" stroke-width="1.5"/></g>`,
  },
  // Save On...: an arrow carrying the document down into another store.
  save_on: {
    size: [16, 16], title: 'Save On...',
    body: c => `<g fill="none" stroke-linejoin="round" stroke-linecap="round">
      ${store(c)}
      <path d="M1.5 2.5h7.5v4.25M6.75 4.75l2.25 2.25 2.25-2.25" stroke="${c.thread}" stroke-width="1.5"/></g>`,
  },
  // Open From...: an arrow bringing the document up out of another store.
  open_from: {
    size: [16, 16], title: 'Open From...',
    body: c => `<g fill="none" stroke-linejoin="round" stroke-linecap="round">
      ${store(c)}
      <path d="M9 7.5V3.5H1.75M3.75 1.5l-2 2 2 2" stroke="${c.thread}" stroke-width="1.5"/></g>`,
  },
  // Document overlays, 7 x 8 px.
  ovr_unsaved: {
    size: [7, 8], title: 'Unsaved',
    body: c => `<path d="M3.5 1v6M1 2.5l5 3M1 5.5l5-3" stroke="${c.ink}" stroke-width="1.3" stroke-linecap="round"/>`,
  },
  ovr_read_only: {
    size: [7, 8], title: 'Read-only',
    body: c => `<path d="M2 4V2.75a1.5 1.5 0 0 1 3 0V4" fill="none" stroke="${c.ink}"/>
      <rect x="0.5" y="4" width="6" height="3.5" rx="0.5" fill="${c.ink}"/>`,
  },
  ovr_upgrade: {
    size: [7, 8], title: 'Upgrade needed',
    body: c => `<path d="M3.5 7.25V1.25M0.75 4l2.75-2.75L6.25 4" fill="none" stroke="${c.thread}" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>`,
  },
  // Element overlays (SH-08), 7 x 8 px.
  ovr_new: {
    size: [7, 8], title: 'New',
    body: c => `<path d="M3.5 1.25v5.5M0.75 4h5.5" stroke="${c.thread}" stroke-width="1.5" stroke-linecap="round"/>`,
  },
  ovr_changed: {
    size: [7, 8], title: 'Changed',
    body: c => `<path d="M3.5 1L6.5 4 3.5 7 0.5 4z" fill="${c.ink}"/>`,
  },
  ovr_conflict: {
    size: [7, 8], title: 'Conflict',
    body: c => `<rect x="0.5" y="0.5" width="6" height="7" rx="1" fill="${c.thread}"/>
      <path d="M3.5 2v2.5" stroke="${c.paper}" stroke-width="1.3" stroke-linecap="round"/>
      <circle cx="3.5" cy="6" r="0.7" fill="${c.paper}"/>`,
  },
  ovr_not_loaded: {
    size: [7, 8], title: 'Not loaded',
    body: c => `<circle cx="3.5" cy="4" r="2.6" fill="none" stroke="${c.ink}" stroke-dasharray="1.35 1.35"/>`,
  },
};

/** The other store Save On... and Open From... reach: a cylinder in ink. */
function store(c) {
  return `<g stroke="${c.ink}"><ellipse cx="10" cy="10" rx="4.5" ry="1.5"/>
    <path d="M5.5 10v3.5c0 .8 2 1.5 4.5 1.5s4.5-.7 4.5-1.5V10"/></g>`;
}

function svg(name, theme) {
  const icon = ICONS[name];
  const [w, h] = icon.size;
  return `<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${h}" viewBox="0 0 ${w} ${h}" role="img" aria-label="${icon.title}"><title>${icon.title}</title>${icon.body(THEMES[theme])}</svg>\n`;
}

const svgDir = 'docs/brand/icons';
const pngDir = 'com.humanfactor.bindery.ui/icons';
mkdirSync(svgDir, { recursive: true });
mkdirSync(join(pngDir, 'dark'), { recursive: true });

const browser = await chromium.launch();
for (const scale of [1, 2]) {
  const page = await browser.newPage({ deviceScaleFactor: scale });
  for (const name of Object.keys(ICONS)) {
    for (const theme of Object.keys(THEMES)) {
      const text = svg(name, theme);
      if (scale === 1) {
        writeFileSync(join(svgDir, `${name}${theme === 'dark' ? '-dark' : ''}.svg`), text);
      }
      const [w, h] = ICONS[name].size;
      await page.setViewportSize({ width: w, height: h });
      await page.setContent(`<html><body style="margin:0;background:transparent">${text}</body></html>`);
      const file = join(pngDir, theme === 'dark' ? 'dark' : '', `${name}${scale === 2 ? '@2x' : ''}.png`);
      await page.locator('svg').screenshot({ path: file, omitBackground: true });
    }
  }
  await page.close();
}
await browser.close();
console.log(`Wrote ${Object.keys(ICONS).length * 2} SVGs to ${svgDir} and PNGs to ${pngDir}`);
