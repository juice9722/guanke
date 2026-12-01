'use strict';
(() => {
  const copy = document.querySelector('[data-copy-support]');
  const email = document.querySelector('#support-email');
  const contactStatus = document.querySelector('[data-contact-status]');
  if (copy && email && contactStatus) {
    copy.addEventListener('click', async () => {
      copy.disabled = true;
      try {
        await navigator.clipboard.writeText(email.textContent.trim());
        contactStatus.textContent = '邮箱已复制';
      } catch { contactStatus.textContent = '请选中邮箱地址复制。'; }
      finally { copy.disabled = false; }
    });
  }
})();
