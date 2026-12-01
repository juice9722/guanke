const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

function load(context, ...names) {
  for (const name of names) {
    const file = path.join(__dirname, '../backend/src/main/resources/static', name + '.js');
    vm.runInContext(fs.readFileSync(file, 'utf8'), context, { filename: file });
  }
}

function userManagement(clipboard, execCommand) {
  const nodes = new Map();
  const requests = [];
  function element(selector) {
    if (!nodes.has(selector)) {
      nodes.set(selector, {
        dataset: {},
        addEventListener() {},
        replaceChildren() {},
        insertRow() { return { insertCell: () => ({}) }; },
      });
    }
    return nodes.get(selector);
  }
  element('meta[name=csrf-header]').content = 'X-CSRF-TOKEN';
  element('meta[name=csrf-token]').content = 'test-token';
  const context = vm.createContext({
    AbortSignal: {}, AbortController, setTimeout, clearTimeout,
    navigator: { clipboard },
    document: { querySelector: element, querySelectorAll: () => [], execCommand },
    async fetch(url, options) {
      requests.push({ url, options });
      return { ok: true, json: async () => ({ page: 0, items: [], totalElements: 0, totalPages: 0 }) };
    },
  });
  load(context, 'request-deadline', 'users');
  return { element, requests };
}

test('user management loads accounts when AbortSignal has no static methods', async () => {
  const { element, requests } = userManagement();
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(requests[0].url, '/ui/users?query=&page=0');
  assert.equal(requests[0].options.signal.aborted, false);
  assert.equal(element('#user-total').textContent, '0 个账号');
  assert.equal(element('#user-message').textContent, '');
});

test('invitation copy works without the clipboard API in an embedded browser', async () => {
  let selected = false;
  const { element } = userManagement(undefined, command => {
    assert.equal(command, 'copy');
    assert.equal(selected, true);
    return true;
  });
  Object.assign(element('#issued-code'), { value: 'fixture-code', focus() {}, select() { selected = true; } });
  await element('#copy-invitation').onclick();
  assert.equal(element('#invite-copy-feedback').textContent, '已复制。');
});

test('invitation copy uses the clipboard API or gives manual instructions if both methods fail', async () => {
  for (const allowed of [true, false]) {
    const { element } = userManagement({
      async writeText(code) {
        assert.equal(code, 'fixture-code');
        if (!allowed) throw new Error('Clipboard unavailable');
      },
    }, () => false);
    Object.assign(element('#issued-code'), { value: 'fixture-code', focus() {}, select() {} });
    await element('#copy-invitation').onclick();
    assert.equal(element('#invite-copy-feedback').textContent, allowed ? '已复制。' : '请长按邀请码，点系统菜单的「复制」。');
  }
});

test('deadline aborts pending response work and distinguishes external cancellation', async () => {
  let expire;
  let cleared = 0;
  const context = vm.createContext({
    AbortSignal: {}, AbortController,
    setTimeout(callback) { expire = callback; return 1; },
    clearTimeout() { cleared++; },
  });
  load(context, 'request-deadline');
  const { run } = vm.runInContext('RequestDeadline', context);
  const pending = signal => new Promise((resolve, reject) =>
    signal.addEventListener('abort', () => reject(new Error('cancelled')), { once: true }));
  const timedOut = run(pending, 20, 'read timed out');
  expire();
  await assert.rejects(timedOut, { message: 'read timed out' });
  const owner = new AbortController();
  const cancelled = run(pending, 20, 'read timed out', owner.signal);
  owner.abort();
  await assert.rejects(cancelled, { message: 'cancelled' });
  assert.equal(cleared, 2);
});
