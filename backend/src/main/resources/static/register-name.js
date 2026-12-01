'use strict';
(() => {
  const input = document.querySelector('#chosen-username');
  if (!input) return;
  const status = document.querySelector('#username-availability');
  const choices = document.querySelector('#username-suggestions');
  let version = 0, timer, active;
  input.addEventListener('input', () => {
    version++; clearTimeout(timer); active?.abort(); choices.replaceChildren(); status.textContent = '';
    const name = input.value.trim();
    if (!/^[a-z0-9][a-z0-9_.-]{2,39}$/.test(name)) return;
    const current = version;
    timer = setTimeout(async () => {
      const controller = new AbortController(); active = controller;
      const deadline = setTimeout(() => controller.abort(), 10000);
      status.textContent = '正在检查账号…';
      try {
        const response = await fetch('/api/auth/username-availability', {method: 'POST',
          headers: {'Content-Type': 'application/json'}, body: JSON.stringify({username: name}), signal: controller.signal});
        const data = await response.json();
        if (current !== version) return;
        if (!response.ok) throw new Error(data.message || '暂时无法检查账号');
        status.textContent = data.available ? '账号可用' : '账号已被使用，可以选择：';
        for (const candidate of (data.suggestions || []).slice(0, 3)) {
          const button = document.createElement('button'); button.type = 'button'; button.textContent = candidate;
          button.onclick = () => { input.value = candidate; input.dispatchEvent(new Event('input')); input.focus(); };
          choices.append(button);
        }
      } catch (error) {
        if (current === version) status.textContent = error.name === 'AbortError' ? '检查超时，提交时会再次核对账号。' : error.message;
      } finally { clearTimeout(deadline); }
    }, 700);
  });
})();
