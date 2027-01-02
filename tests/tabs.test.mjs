// «أفلام» and «مسلسلات» (src/tabs.html) in a real browser, offline: TMDB is played by this file.
// What the remote is on, what the billboard shows and what OK opens must always be the same title.
//   node tests/tabs.test.mjs     (needs playwright, like page.test.mjs)
import { chromium } from 'playwright';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const PAGE = pathToFileURL(path.join(ROOT, 'src/tabs.html')).href;
const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==', 'base64');
let failed = 0;
const check = (name, ok, detail = '') => {
  console.log((ok ? 'PASS ' : 'FAIL ') + name + (ok ? '' : '  -> ' + JSON.stringify(detail)));
  if (!ok) failed++;
};
const title = id => ({ id, title: 'T' + id, name: 'T' + id, overview: 'about ' + id, backdrop_path: `/b${id}.jpg`, genre_ids: [] });
const list = (from, n = 20) => Array.from({ length: n }, (_, i) => title(from + i));
const slim = x => ({ id: x.id, k: 'movie', t: x.title, ar: '', o: x.overview, b: x.backdrop_path, p: '', d: '', v: 0, g: [], ad: false });

const browser = await chromium.launch(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : {});

// rows(path): a row's titles; image(url): ms before that picture arrives; gate: the lists wait for it
async function open({ kind = 'movie', rows = (p, page) => page === 1 ? list(100) : [], feed = null, image = () => 0, cache = null, gate = null } = {}) {
  const ctx = await browser.newContext({ viewport: { width: 960, height: 540 } });
  const json = (r, o) => r.fulfill({ json: o, headers: { 'Access-Control-Allow-Origin': '*' } });
  await ctx.route(/^https?:/, async r => {
    const u = new URL(r.request().url());
    if (u.hostname === 'image.tmdb.org') {
      await new Promise(s => setTimeout(s, image(u.pathname)));
      return r.fulfill({ body: PNG, contentType: 'image/png' }).catch(() => {});
    }
    if (u.hostname === 'lists.test') {
      const o = feed[u.pathname];
      return o ? json(r, o) : r.fulfill({ status: 404, body: '' });
    }
    const p = u.pathname.slice(3);
    if (p === 'search/keyword') { const w = u.searchParams.get('query'), id = { 'psychological thriller': 11, spy: 21, espionage: 22 }[w];
      return json(r, { results: [{ id: 999, name: w + ' series' }, ...(id ? [{ id, name: w }] : [])] }); }
    if (p.startsWith('find/')) return json(r, { movie_results: [{ id: 7, title: 'اسم عربي', genre_ids: [] }], tv_results: [] });
    if (p.startsWith('genre/')) return json(r, { genres: [] });
    const one = p.match(/^(movie|tv)\/(\d+)$/);
    if (one) return json(r, title(+one[2]));
    if (gate) await gate;
    return json(r, { results: rows(p, +u.searchParams.get('page'), u.searchParams.get('language'), u) });
  });
  if (cache) await ctx.addInitScript(([k, c]) => localStorage.setItem('rows:' + k, JSON.stringify(c)), [kind, cache]);
  const p = await ctx.newPage();
  const errors = [];
  p.on('pageerror', e => errors.push(e.message));
  await p.goto(`${PAGE}#kind=${kind}&key=test${feed ? '&feed=https://lists.test/me' : ''}`);
  await p.waitForSelector('.card');
  await p.evaluate(() => baytiActive(true));   // as the launcher does when the remote comes into the page: the focused card grows
  await p.waitForTimeout(350);
  return { p, ctx, errors };
}
// the title under the focus ring, where its card stands, the billboard's title and its picture
const state = p => p.evaluate(() => {
  const card = document.querySelector('.card.f'), r = card.getBoundingClientRect(), on = document.querySelectorAll('.bill .img.on');
  return { card: card.querySelector('.t div').textContent, right: Math.round(innerWidth - (r.right + r.left) / 2 - card.offsetWidth / 2), edge: Math.round(innerWidth * .036),
    bill: (document.querySelector('#info h1') || {}).textContent, imgs: on.length, img: on.length ? on[0].style.backgroundImage.replace(/.*\/b(\d+)\.jpg.*/, 'T$1') : '' };
});
const same = s => s.card === s.bill && s.card === s.img && s.imgs === 1;
const atEdge = s => Math.abs(s.right - s.edge) <= 2;

for (const kind of ['movie', 'tv']) {   // the focused card holds the right edge however fast the remote is pressed
  const { p, ctx, errors } = await open({ kind });
  await p.keyboard.press('ArrowLeft');
  await p.waitForTimeout(1000);
  const one = await state(p);
  check(`${kind}: one press: the 2nd title, at the right edge`, one.card === 'T101' && same(one) && atEdge(one), one);
  for (let i = 0; i < 11; i++) await p.keyboard.press('ArrowLeft');
  await p.waitForTimeout(1000);
  let s = await state(p);
  check(`${kind}: 11 more quick presses: the 13th title everywhere, its card at the right edge`, !errors.length && s.card === 'T112' && same(s) && atEdge(s), { s, errors });
  for (let i = 0; i < 5; i++) await p.keyboard.press('ArrowRight');
  await p.waitForTimeout(1000);
  s = await state(p);
  check(`${kind}: 5 quick presses back: the 8th title, at the right edge`, s.card === 'T107' && same(s) && atEdge(s), s);
  await ctx.close();
}
{   // «الإعلان»: the film's own trailer, not a teaser or a clip, and its id is what the launcher is given
  const { p, ctx, errors } = await open();
  const r = await p.evaluate(async () => {
    const v = (key, type, o = {}) => ({ key, type, site: 'YouTube', iso_639_1: 'en', ...o }), out = [], sent = [];
    B.trailer = id => sent.push(id);
    for (const results of [[v('teaser0001', 'Teaser', { official: true }), v('clip000001', 'Clip'), v('trailer001', 'Trailer'), v('trailer002', 'Trailer', { official: true })],
      [v('teaser0002', 'Teaser', { iso_639_1: 'ar' }), v('trailer003', 'Trailer', { official: true }), v('trailer004', 'Trailer', { iso_639_1: 'ar' })],
      [v('teaser0003', 'Teaser')], [v('vimeo00001', 'Trailer', { site: 'Vimeo' })]]) {
      api = async () => ({ overview: 'x', videos: { results } });
      await openDetails({ k: 'movie', id: 5, t: 'T' });
      out.push(DET.trailer);
      const b = detButtons().find(b => b.label.includes('الإعلان')); if (b) b.run();
      closeDetails();
    }
    return { out, sent };
  }).catch(e => String(e));
  check('trailer: an official trailer before a teaser, an Arabic one first, a teaser only when there is no other', !errors.length
    && JSON.stringify(r.out) === '["trailer002","trailer004","teaser0003",null]' && r.sent.join() === 'trailer002,trailer004,teaser0003', { r, errors });
  await ctx.close();
}
{   // the lists kept from last time are shown, then TMDB's new ones come, one title further along
  let go, asked = 0; const gate = new Promise(s => go = s);
  const { p, ctx, errors } = await open({ gate, rows: (p, page) => page > 1 ? [] : list(p.startsWith('trending') ? 99 : 1000 * ++asked),
    cache: { at: Date.now() - 7 * 3600e3, feed: '', rows: [{ key: 'trending/movie/week', title: 'الأكثر رواجًا هذا الأسبوع', items: list(100).map(slim) }] } });
  for (let i = 0; i < 3; i++) await p.keyboard.press('ArrowLeft');
  await p.waitForTimeout(800);
  const before = await state(p);
  go();
  await p.waitForFunction(() => Date.now() - JSON.parse(localStorage.getItem('rows:movie')).at < 60000);
  await p.waitForTimeout(800);
  const after = await state(p);
  check('new lists: the focus stays on its title', before.card === 'T103' && after.card === 'T103' && same(after) && atEdge(after), { before, after, errors });
  await p.keyboard.press('ArrowLeft');
  await p.waitForTimeout(800);
  const next = await state(p);
  await p.keyboard.press('Enter');
  const det = await p.textContent('#det h1');
  check('new lists: the next card, the billboard and the details are one title', same(next) && det === next.card, { next, det });
  check('new lists: every new row is on the screen', await p.evaluate(() => document.querySelectorAll('.row').length === PLAN.filter(x => x.path).length));
  await ctx.close();
}
{   // a picture that comes late does not take the place of the title's own
  const { p, ctx } = await open({ image: u => /w1280\/b101/.test(u) ? 1500 : 0 });
  await p.waitForTimeout(500);
  await p.keyboard.press('ArrowLeft'); await p.waitForTimeout(400);   // T101: its picture is on its way
  await p.keyboard.press('ArrowLeft'); await p.waitForTimeout(700);
  const s1 = await state(p);
  await p.waitForTimeout(1500);
  const s2 = await state(p);
  check('a late picture: the billboard keeps the focused title\'s own', s1.card === 'T102' && same(s1) && same(s2), { s1, s2 });
  await ctx.close();
}

const meta = (n, type = 'movie') => ({ id: 'tt000' + n, imdb_id: 'tt000' + n, type, name: 'M' + n, releaseInfo: '2020', imdbRating: '7.5', description: 'about',
  background: `https://image.tmdb.org/t/p/w1280/b${n}.jpg`, landscapePoster: `https://lists.test/art/${n}.jpg` });
const metas = (from, n = 5) => Array.from({ length: n }, (_, i) => meta(from + i));
const rowsOf = p => p.evaluate(() => DATA.map(r => ({ key: r.key, title: r.title, t: r.items.map(x => x.t) })));
{   // «قوائمي»: the owner's lists in their places among TMDB's, each title by its own type; the watch button gets its IMDb id
  const feed = {
    '/me/manifest.json': { catalogs: [{ id: 'watchlist', type: 'movie', name: 'قائمة المشاهدة' }, { id: 'tonight', type: 'movie', name: 'اختيار الليلة' },
      { id: 'because', type: 'movie', name: 'لأنك أحببت' }] },
    '/me/catalog/movie/tonight.json': { metas: metas(501, 1) },
    '/me/catalog/movie/watchlist.json': { metas: [...metas(501), meta(900, 'series'), { ...meta(901), background: "https://x.test/a')", landscapePoster: '' }] },
  };   // «because» is in the manifest but cannot be read
  const { p, ctx, errors } = await open({ feed });
  const r = await rowsOf(p);
  check('my lists: tonight, the watchlist, then TMDB; a list that fails is left out',
    !errors.length && r[0].title === 'اختيار الليلة' && r[1].title === 'قائمة المشاهدة' && r[2].key === 'trending/movie/week' && !r.some(x => x.key === 'mine:because'), { r, errors });
  check('my lists: no series in the films tab, no unsafe picture address', r[1].t.join() === 'M501,M502,M503,M504,M505', r[1]);
  await p.waitForTimeout(700);
  const s = await state(p), ar = await p.textContent('#info .ar'), meta1 = await p.textContent('#info .meta');
  check('my lists: the billboard has the English name, the Arabic one and the IMDb rating', s.card === 'M501' && s.bill === 'M501' && s.img === 'T501' && ar === 'اسم عربي' && /IMDb/.test(meta1), { s, ar, meta1 });
  const w = await p.evaluate(async () => { const got = []; B.watch = (...a) => got.push(a); await openDetails(DATA[0].items[0]);
    const x = DET.x; B.watch(x.k, String(x.mid), x.tt); return got; });
  check('my lists: it opens by its IMDb and TMDB ids', JSON.stringify(w) === '[["movie","7","tt000501"]]', w);
  await ctx.close();
}
{   // the address of the lists does not answer: TMDB's rows, all of them
  const { p, ctx } = await open({ feed: {}, rows: (p, page) => page > 1 ? [] : list(1000 + 100 * p.length) });
  const r = await rowsOf(p);
  check('my lists: not reachable: TMDB\'s rows', r.length >= 2 && r.every(x => !x.key.startsWith('mine:')) && r.some(x => x.title === 'إثارة وجريمة' || x.title === 'الأكثر رواجًا هذا الأسبوع'), r);
  await ctx.close();
}
{   // TMDB's rows: English name first, a title once in the page, no animation
  const { p, ctx } = await open({ rows: (path, page, lang) => page > 1 ? [] : [
    { ...title(1), title: lang === 'ar' ? 'الأول' : 'First' }, { ...title(2), genre_ids: [16] }, title(path.startsWith('trending') ? 3 : 4)] });
  const r = await rowsOf(p), card = await p.locator('.card').first().innerText();
  check('TMDB rows: the English name with the Arabic one under it', /^First\s+الأول$/.test(card.trim()), card);
  check('TMDB rows: a title once, no animation', r.length === 2 && r[0].t.join() === 'First,T3' && r[1].t.join() === 'T4', r);
  await ctx.close();
}

const press = async (p, key, n) => { for (let i = 0; i < n; i++) { await p.keyboard.press(key); await p.waitForTimeout(40); } await p.waitForTimeout(900); };
const rowState = (p, key) => p.evaluate(k => { const i = DATA.findIndex(r => r.key === k), r = DATA[i], t = r.items.map(x => x.t);
  return { n: t.length, cards: track.children[i].querySelectorAll('.card').length, twice: t.length - new Set(t).size, end: !!r.end,
    sameOrder: [...track.children[i].querySelectorAll('.card')].every((c, j) => c.querySelector('.t div').textContent === t[j]) }; }, key);
{   // TMDB's rows go on while the remote goes on, up to 100, and nothing is shown twice
  const asked = [];
  const { p, ctx, errors } = await open({ rows: (path, page) => { if (path.startsWith('trending')) { asked.push(page); return list(100 + 20 * (page - 1)); } return page === 1 ? list(5000) : []; } });
  const before = await rowState(p, 'trending/movie/week');
  await press(p, 'ArrowLeft', 45);
  const s = await state(p), r = await rowState(p, 'trending/movie/week');
  check('scrolling on: 20 titles at first, more as the row goes', !errors.length && before.n === 20 && r.n > 45 && r.n < 100 && r.cards === r.n && r.sameOrder && !r.twice, { before, r, errors });
  check('scrolling on: the 46th title everywhere, at the right edge', s.card === 'T145' && same(s) && atEdge(s), s);
  await press(p, 'ArrowLeft', 70);
  const e = await state(p), r2 = await rowState(p, 'trending/movie/week');
  check('scrolling on: 100 titles at most, and the remote stops at the last', r2.n === 100 && e.card === 'T199' && same(e) && atEdge(e) && Math.max(...asked) <= 6, { r2, e, asked });
  await ctx.close();
}
{   // a list of the owner's: its pages by skip=N, its end a 404; a refresh meanwhile does not throw the remote back
  const feed = { '/me/manifest.json': { catalogs: [{ id: 'watchlist', type: 'movie', name: 'قائمة المشاهدة' }] },
    '/me/catalog/movie/watchlist.json': { metas: metas(500, 20) }, '/me/catalog/movie/watchlist/skip=20.json': { metas: metas(520, 20) },
    '/me/catalog/movie/watchlist/skip=40.json': { metas: metas(540, 7) } };
  const { p, ctx, errors } = await open({ feed });
  await press(p, 'ArrowLeft', 30);
  const s = await state(p);
  await p.evaluate(async () => { AT = 0; await refresh(); });
  await p.waitForTimeout(700);
  const s2 = await state(p);
  check('my lists: the 31st title, and it stays when the lists are refreshed', s.card === 'M530' && same({ ...s, card: 'T530', bill: 'T530' }) && s2.card === 'M530' && atEdge(s2), { s, s2, errors });
  await press(p, 'ArrowLeft', 30);
  const e = await state(p), r = await rowState(p, 'mine:watchlist');
  check('my lists: they end where the list ends', e.card === 'M546' && r.n === 47 && r.end && !r.twice && r.sameOrder && !errors.length, { e, r, errors });
  await ctx.close();
}
{   // a list without pages gives the same titles for every skip: they are not added again
  const same20 = { metas: metas(500, 20) };
  const { p, ctx } = await open({ feed: { '/me/manifest.json': { catalogs: [{ id: 'watchlist', type: 'movie', name: 'قائمة' }] },
    '/me/catalog/movie/watchlist.json': same20, '/me/catalog/movie/watchlist/skip=20.json': same20 } });
  await press(p, 'ArrowLeft', 25);
  const r = await rowState(p, 'mine:watchlist'), s = await state(p);
  check('my lists: a list without pages stays as it is', r.n === 20 && r.end && s.card === 'M519', { r, s });
  await ctx.close();
}

{   // the series' rows by mood: each asks for its own, a topic by its number at TMDB, and never too many requests at once
  const asked = {}, from = {};
  const { p, ctx, errors } = await open({ kind: 'tv', rows: (path, page, lang, u) => { const q = u.searchParams, k = [q.get('with_original_language'), q.get('with_genres'), q.get('with_keywords'), path].join('/');
    asked[k] = q; from[k] = from[k] || 1000 * (Object.keys(from).length + 1); return page > 1 ? [] : list(from[k]); } });
  const r = await rowsOf(p), t = r.map(x => x.title), topics = Object.values(asked).map(q => q.get('with_keywords')).filter(Boolean);
  check('moods: Arabic comedy, Arabic crime, psychological thrillers and the others are rows of their own',
    !errors.length && ['كوميديا عربية', 'جريمة وإثارة عربية', 'إثارة نفسية', 'جواسيس ومؤامرات', 'تحقيقات بريطانية', 'وثائقيات'].every(x => t.includes(x)), { t, errors });
  check('moods: a topic is asked for by the number of that very name; one TMDB does not know is no row', topics.includes('11') && topics.includes('21|22') && !t.includes('قصص حقيقية') && !t.includes('مستقبل مظلم'), { topics, t });
  check('moods: never more than 8 requests at a time', await p.evaluate(async () => { const real = window.fetch; let now = 0, most = 0;
    window.fetch = async () => { now++; most = Math.max(most, now); await new Promise(s => setTimeout(s, 20)); now--; return { ok: true, json: async () => ({}) }; };
    await Promise.all(Array.from({ length: 40 }, () => api('x'))); window.fetch = real; return most === 8 && now === 0 && OUT === 0; }));
  await ctx.close();
}

await Promise.race([browser.close(), new Promise(s => setTimeout(s, 5000))]);   // some Chromes never answer the close
console.log(failed ? `\n${failed} failed` : '\nall tab tests passed');
process.exit(failed ? 1 : 0);
