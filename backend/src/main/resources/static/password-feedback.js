'use strict';
(() => {
  const common = new Set(['password', 'password123', '12345678', '123456789', 'qwerty123', 'admin123', 'abcdefgh']);
  function inspect(value, account = '') {
    const length = value.length >= 8 && value.length <= 16;
    const classes = Number(/\p{L}/u.test(value)) + Number(/\p{Nd}/u.test(value))
      + Number(/[^\p{L}\p{Nd}]/u.test(value)) >= 2;
    const simple = common.has(value.toLowerCase()) || value.toLowerCase() === account.trim().toLowerCase()
      || new Set(value).size < 2;
    const error = !value ? '请填写密码' : !length ? '密码需为8–16位'
      : !classes ? '密码需包含字母、数字、符号中的至少两类'
      : simple ? '密码过于简单，请换一个密码' : '';
    return {length, classes, error};
  }
  function attach(form, index) {
    const password = form.querySelector('[data-password-primary]');
    const confirmation = form.querySelector('[name=confirmPassword]');
    if (!password || !confirmation) return;
    const rules = [...form.querySelectorAll('.field-rules li')];
    let edited = false, confirmationEdited = false;
    function errorLine(field, suffix) {
      const line = document.createElement('p');
      line.id = `password-feedback-${index}-${suffix}`;
      line.className = 'field-error'; line.hidden = true;
      line.setAttribute('aria-live', 'polite');
      field.closest('label').insertAdjacentElement('afterend', line);
      field.setAttribute('aria-describedby', line.id);
      return line;
    }
    const passwordError = errorLine(password, 'primary');
    const confirmationError = errorLine(confirmation, 'confirmation');
    function show(field, line, error) {
      line.textContent = error; line.hidden = !error;
      field.setCustomValidity(error);
      if (error) field.setAttribute('aria-invalid', 'true');
      else field.removeAttribute('aria-invalid');
    }
    function update() {
      const result = inspect(password.value, form.dataset.loginAccount || form.querySelector('[name=username]')?.value || '');
      const labels = ['8–16位数字、字母或符号', '至少包含其中两类'];
      [result.length, result.classes].forEach((ok, i) => {
        if (!rules[i]) return;
        rules[i].dataset.state = !edited ? 'neutral' : ok ? 'valid' : 'invalid';
        rules[i].textContent = (!edited ? '○ ' : ok ? '✓ ' : '× ') + labels[i];
      });
      show(password, passwordError, edited ? result.error : '');
      show(confirmation, confirmationError, !confirmationEdited ? '' : !confirmation.value
        ? '请再次输入密码' : confirmation.value !== password.value ? '两次输入的密码不一致' : '');
    }
    password.addEventListener('input', () => { edited = true; update(); });
    confirmation.addEventListener('input', () => { confirmationEdited = true; update(); });
    form.querySelector('[name=username]')?.addEventListener('input', update);
    for (const field of [password, confirmation]) {
      field.addEventListener('invalid', event => {
        event.preventDefault();
        if (field === password) edited = true; else confirmationEdited = true;
        update();
        if (field === password || !password.validationMessage) field.focus();
      });
    }
    form.addEventListener('reset', () => {
      edited = false; confirmationEdited = false; queueMicrotask(update);
    });
    update();
  }
  if (typeof module !== 'undefined') module.exports = {inspect, attach};
  if (typeof document !== 'undefined') document.querySelectorAll('[data-password-feedback]').forEach(attach);
})();
