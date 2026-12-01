const {test} = require('node:test');
const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const vm = require('node:vm');
const source = readFileSync('backend/src/main/resources/static/studio-navigation.js', 'utf8');

function page(hash) {
 const links = ['report', 'members'].map(view => ({
  dataset: {view}, active: false, attrs: {},
  classList: {toggle(name, active) { links.find(link => link.dataset.view === view).active = active; }},
  setAttribute(name, value) { this.attrs[name] = value; },
  removeAttribute(name) { delete this.attrs[name]; }
 }));
 const document = {querySelectorAll: () => links, title: ''};
 const context = {window: {}, location: {hash}, document};
 // No fetch, chart library or business script: selection must work before any of them.
 vm.runInNewContext(source, context);
 return {links, document, navigation: context.window.StudioNavigation};
}

test('direct classroom entry is selected before data or chart loading', () => {
 const {links, document} = page('#members');
 assert.deepEqual(links.map(link => link.active), [false, true]);
 assert.equal(links[0].attrs['aria-current'], undefined);
 assert.equal(links[1].attrs['aria-current'], 'page');
 assert.equal(document.title, '班级与课堂 · 观课');
});
test('report, missing and obsolete fragments consistently fall back to report', () => {
 for (const hash of ['#report', '', '#overview', '#unknown']) {
  const {links, navigation} = page(hash);
  assert.equal(navigation.current(), 'report');
  assert.deepEqual(links.map(link => link.active), [true, false]);
 }
});
test('switching either way updates one selected link synchronously', () => {
 const {links, navigation} = page('#report');
 navigation.select('members');
 assert.deepEqual(links.map(link => link.active), [false, true]);
 navigation.select('report');
 assert.deepEqual(links.map(link => link.active), [true, false]);
 assert.equal(links[1].attrs['aria-current'], undefined);
});
