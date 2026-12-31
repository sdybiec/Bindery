// Draws Bindery's Eclipse icons and overlays (docs/spec/04-icons.md) as SVG, light and dark, into
// docs/brand/icons, and renders each to PNG at 1x and 2x into the icons folder of the bundle that ships it:
// com.humanfactor.emf.bindery.ui unless the icon names other bundles.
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

// The offline engines' UI bundles, which ship one drawing each for Checkout and Share (04-icons.md, Action icons).
const OFFLINE = ['com.humanfactor.emf.bindery.engine.vellum.ui', 'com.humanfactor.emf.bindery.engine.emfstore.ui'];

// Each icon: size [width, height] in px at 1x, body(colors) giving the SVG content, and the bundles that ship it
// if not com.humanfactor.emf.bindery.ui.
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
  // CDO engine: a live repository, a store in ink with the thread-colored dot of an open connection.
  cdo: {
    size: [16, 16], title: 'CDO engine', bundles: ['com.humanfactor.emf.bindery.engine.cdo.ui'],
    body: c => `<g fill="none" stroke="${c.ink}" stroke-linejoin="round">
      <ellipse cx="7" cy="4" rx="5.5" ry="2"/>
      <path d="M1.5 4v8.5c0 1.1 2.5 2 5.5 2s5.5-.9 5.5-2V4M1.5 8.25c0 1.1 2.5 2 5.5 2s5.5-.9 5.5-2"/></g>
      <circle cx="13" cy="12.5" r="2.25" fill="${c.thread}"/>`,
  },
  // Commit: an arrow sending the changes up into the server's store. CDO and the offline engines share it.
  commit: {
    size: [16, 16], title: 'Commit',
    body: c => `<g fill="none" stroke-linejoin="round" stroke-linecap="round">
      <g stroke="${c.ink}"><ellipse cx="8" cy="3" rx="5.5" ry="1.5"/>
        <path d="M2.5 3v2.5c0 .8 2.5 1.5 5.5 1.5s5.5-.7 5.5-1.5V3"/></g>
      <path d="M8 14.5V9M5.5 11.25L8 8.75l2.5 2.5" stroke="${c.thread}" stroke-width="1.5"/></g>`,
  },
  // Rollback: an arrow turning back over the server's store, discarding the uncommitted changes.
  rollback: {
    size: [16, 16], title: 'Rollback', bundles: ['com.humanfactor.emf.bindery.engine.cdo.ui'],
    body: c => `<g fill="none" stroke-linejoin="round" stroke-linecap="round">
      ${store(c)}
      <path d="M11.5 7.25V6a3 3 0 0 0-3-3H3.75M5.75 1.25L3.75 3l2 1.75" stroke="${c.thread}" stroke-width="1.5"/></g>`,
  },
  // Vellum engine: a sheet of vellum with a curled foot, stitched down its margin in the thread color.
  vellum: {
    size: [16, 16], title: 'Vellum engine', bundles: ['com.humanfactor.emf.bindery.engine.vellum.ui'],
    body: c => `<g fill="none" stroke-linejoin="round" stroke-linecap="round">
      <path d="M3.5 1.5h9v10.5c0 1.4-1 2.5-2.25 2.5H3.5z" stroke="${c.ink}"/>
      <path d="M12.5 12c0-1.1-.9-1.75-2-1.75s-2 .75-2 2.25" stroke="${c.ink}"/>
      <path d="M6 3.5v7.5" stroke="${c.thread}" stroke-width="1.5" stroke-dasharray="1.5 1.25"/></g>`,
  },
  // Update: an arrow bringing the server's newer versions down out of its store. The offline engines share it.
  update: {
    size: [16, 16], title: 'Update',
    body: c => `<g fill="none" stroke-linejoin="round" stroke-linecap="round">
      <g stroke="${c.ink}"><ellipse cx="8" cy="3" rx="5.5" ry="1.5"/>
        <path d="M2.5 3v2.5c0 .8 2.5 1.5 5.5 1.5s5.5-.7 5.5-1.5V3"/></g>
      <path d="M8 8.75v5.5M5.5 11.75L8 14.25l2.5-2.5" stroke="${c.thread}" stroke-width="1.5"/></g>`,
  },
  // Sync: Update then Commit, one arrow down and one up beside the server's store, drawn as one thread.
  sync: {
    size: [16, 16], title: 'Sync',
    body: c => `<g fill="none" stroke-linejoin="round" stroke-linecap="round">
      <g stroke="${c.ink}"><ellipse cx="8" cy="3" rx="5.5" ry="1.5"/>
        <path d="M2.5 3v2.5c0 .8 2.5 1.5 5.5 1.5s5.5-.7 5.5-1.5V3"/></g>
      <path d="M5 9v5.25M3 12.25l2 2 2-2M11 14.25V9M9 11l2-2 2 2" stroke="${c.thread}" stroke-width="1.5"/></g>`,
  },
  // Checkout: the server's store, and an arrow bringing a model down into a local page. The offline engines share it.
  checkout: {
    size: [16, 16], title: 'Checkout', bundles: OFFLINE,
    body: c => `<g fill="none" stroke-linejoin="round" stroke-linecap="round">
      <g stroke="${c.ink}"><ellipse cx="8" cy="3" rx="5.5" ry="1.5"/>
        <path d="M2.5 3v2.5c0 .8 2.5 1.5 5.5 1.5s5.5-.7 5.5-1.5V3"/>
        <path d="M2.5 9.5h4l2 2v3h-6z"/></g>
      <path d="M12 8.75v5.5M10 12.25l2 2 2-2" stroke="${c.thread}" stroke-width="1.5"/></g>`,
  },
  // Share: a local page, and an arrow sending it up into the server's store for the first time. The offline engines
  // share it.
  share: {
    size: [16, 16], title: 'Share', bundles: OFFLINE,
    body: c => `<g fill="none" stroke-linejoin="round" stroke-linecap="round">
      <g stroke="${c.ink}"><ellipse cx="8" cy="3" rx="5.5" ry="1.5"/>
        <path d="M2.5 3v2.5c0 .8 2.5 1.5 5.5 1.5s5.5-.7 5.5-1.5V3"/>
        <path d="M2.5 9.5h4l2 2v3h-6z"/></g>
      <path d="M12 14.25v-5.5M10 10.75l2-2 2 2" stroke="${c.thread}" stroke-width="1.5"/></g>`,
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
  // CDO's lock overlays: a key for a lock you hold, a padlock in the thread color for one someone else holds
  // (Read-only's padlock is in ink).
  ovr_locked_by_you: {
    size: [7, 8], title: 'Locked by you',
    body: c => `<g fill="none" stroke="${c.ink}" stroke-linecap="round"><circle cx="3.5" cy="2.25" r="1.6"/>
      <path d="M3.5 3.85V7.5M3.5 5.75h1.75M3.5 7.25h1.25"/></g>`,
  },
  // Offline engines' Out of date: the server has newer changes; a thread arrow coming down from a bar, the reverse
  // of Pending commit, so it doesn't read as Upgrade needed's rising arrow in the same corner.
  ovr_out_of_date: {
    size: [7, 8], title: 'Out of date',
    body: c => `<path d="M0.75 1h5.5M3.5 3v4.25M1.5 5.25l2 2 2-2" fill="none" stroke="${c.thread}" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round"/>`,
  },
  // CDO's Disconnected: a broken line, two ends in the thread color with a gap between them.
  ovr_disconnected: {
    size: [7, 8], title: 'Disconnected',
    body: c => `<path d="M0.75 6.75l1.75-1.75M6.25 1.25L4.5 3M1.25 1.75l4.5 4.5" fill="none" stroke="${c.thread}" stroke-width="1.3" stroke-linecap="round"/>`,
  },
  // Offline engines' Pending commit: saved locally, waiting to go up; an ink arrow rising to a bar.
  ovr_pending_commit: {
    size: [7, 8], title: 'Pending commit',
    body: c => `<path d="M0.75 1h5.5M3.5 7.25V3M1.5 5l2-2 2 2" fill="none" stroke="${c.ink}" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round"/>`,
  },
  ovr_locked_by_others: {
    size: [7, 8], title: 'Locked by someone else',
    body: c => `<path d="M2 4V2.75a1.5 1.5 0 0 1 3 0V4" fill="none" stroke="${c.thread}"/>
      <rect x="0.5" y="4" width="6" height="3.5" rx="0.5" fill="${c.thread}"/>`,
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
const pngDirs = name => (ICONS[name].bundles ?? ['com.humanfactor.emf.bindery.ui']).map(b => join(b, 'icons'));
// The same SVGs ship in web/icons, for TypeScript apps (00-overview.md, Sapwood).
const webDir = 'web/icons';
mkdirSync(svgDir, { recursive: true });
mkdirSync(webDir, { recursive: true });
for (const name of Object.keys(ICONS)) {
  for (const dir of pngDirs(name)) {
    mkdirSync(join(dir, 'dark'), { recursive: true });
  }
}

const browser = await chromium.launch();
for (const scale of [1, 2]) {
  const page = await browser.newPage({ deviceScaleFactor: scale });
  for (const name of Object.keys(ICONS)) {
    for (const theme of Object.keys(THEMES)) {
      const text = svg(name, theme);
      if (scale === 1) {
        for (const dir of [svgDir, webDir]) {
          writeFileSync(join(dir, `${name}${theme === 'dark' ? '-dark' : ''}.svg`), text);
        }
      }
      const [w, h] = ICONS[name].size;
      await page.setViewportSize({ width: w, height: h });
      await page.setContent(`<html><body style="margin:0;background:transparent">${text}</body></html>`);
      for (const dir of pngDirs(name)) {
        const file = join(dir, theme === 'dark' ? 'dark' : '', `${name}${scale === 2 ? '@2x' : ''}.png`);
        await page.locator('svg').screenshot({ path: file, omitBackground: true });
      }
    }
  }
  await page.close();
}
await browser.close();
console.log(`Wrote ${Object.keys(ICONS).length * 2} SVGs to ${svgDir} and ${webDir}, and their PNGs to each bundle's icons folder`);
