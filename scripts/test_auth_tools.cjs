const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const source = fs.readFileSync('backend/src/main/resources/static/auth-tools.js', 'utf8');
function fixture(clipboard) {
  const nodes = new Map();
  const node = key => {
    if (!nodes.has(key)) nodes.set(key, {textContent: '', listeners: {},
      addEventListener(type, fn) {this.listeners[type] = fn;}});
    return nodes.get(key);
  };
  node('#support-email').textContent = 'contact@example.com';
  vm.runInNewContext(source, {document: {querySelector: node}, navigator: {clipboard}});
  return {node, copy: () => node('[data-copy-support]').listeners.click()};
}
test('copy only writes visible contact email and reports denied clipboard', async () => {
  let copied;
  const f = fixture({writeText: async text => {copied = text;}}); await f.copy();
  assert.equal(copied, 'contact@example.com');
  assert.equal(f.node('[data-contact-status]').textContent, '邮箱已复制');
  const missing = fixture(undefined); await missing.copy();
  assert.equal(missing.node('[data-contact-status]').textContent, '请选中邮箱地址复制。');
});
