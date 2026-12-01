'use strict';

// Keep the native select as the data boundary; enhance only the visible chooser.
document.querySelectorAll('.scope-toolbar select').forEach(select => {
  const wrapper = document.createElement('div');
  wrapper.className = 'scope-picker';
  const trigger = document.createElement('button');
  trigger.type = 'button';
  trigger.id = `${select.id}-trigger`;
  trigger.className = 'scope-trigger';
  trigger.setAttribute('role', 'combobox');
  trigger.setAttribute('aria-haspopup', 'listbox');
  trigger.setAttribute('aria-expanded', 'false');
  const menu = document.createElement('div');
  menu.id = `${select.id}-options`;
  menu.className = 'scope-options';
  menu.setAttribute('role', 'listbox');
  menu.hidden = true;
  trigger.setAttribute('aria-controls', menu.id);
  const label = document.querySelector(`label[for="${select.id}"]`);
  if (label) {
    label.id ||= `${select.id}-label`;
    label.htmlFor = trigger.id;
    trigger.setAttribute('aria-labelledby', label.id);
    menu.setAttribute('aria-labelledby', label.id);
  }
  select.after(wrapper);
  wrapper.append(trigger, menu);
  select.hidden = true;
  let active = 0, search = '', searchAt = 0;
  const options = () => [...select.options];
  const enabled = () => options().map((option, index) => option.disabled ? -1 : index).filter(index => index >= 0);

  function close() {
    menu.hidden = true;
    trigger.setAttribute('aria-expanded', 'false');
    trigger.removeAttribute('aria-activedescendant');
  }
  function highlight(index) {
    active = index;
    [...menu.children].forEach((row, i) => row.classList.toggle('is-focused', i === active));
    const row = menu.children[active];
    if (row) {
      trigger.setAttribute('aria-activedescendant', row.id);
      row.scrollIntoView({block: 'nearest'});
    }
  }
  function open() {
    if (trigger.disabled) return;
    menu.hidden = false;
    trigger.setAttribute('aria-expanded', 'true');
    highlight(select.selectedIndex >= 0 ? select.selectedIndex : enabled()[0]);
  }
  function commit() {
    if (options()[active] && !options()[active].disabled) {
      const changed = select.selectedIndex !== active;
      select.selectedIndex = active;
      sync();
      if (changed) select.dispatchEvent(new Event('change', {bubbles: true}));
    }
    close();
  }
  function sync() {
    close();
    trigger.textContent = select.selectedOptions[0]?.textContent || '暂无选项';
    trigger.disabled = select.disabled || !enabled().length;
    menu.replaceChildren();
    options().forEach((option, index) => {
      const row = document.createElement('div');
      row.id = `${menu.id}-${index}`;
      row.className = 'scope-option';
      row.setAttribute('role', 'option');
      row.setAttribute('aria-selected', String(option.selected));
      row.setAttribute('aria-disabled', String(option.disabled));
      row.textContent = option.textContent;
      row.addEventListener('pointerdown', event => event.preventDefault());
      row.addEventListener('click', () => {
        if (option.disabled) return;
        active = index;
        commit();
        trigger.focus();
      });
      menu.append(row);
    });
  }
  trigger.addEventListener('click', () => menu.hidden ? open() : close());
  trigger.addEventListener('keydown', event => {
    const wasOpen = !menu.hidden;
    if (event.key === 'Escape') { close(); event.preventDefault(); return; }
    if (event.key === 'Tab') { if (wasOpen) commit(); return; }
    if (event.key === 'Enter' || event.key === ' ') {
      event.preventDefault();
      wasOpen ? commit() : open();
      return;
    }
    if (['ArrowDown', 'ArrowUp', 'Home', 'End', 'PageDown', 'PageUp'].includes(event.key)) {
      event.preventDefault();
      if (!wasOpen) open();
      const indexes = enabled();
      if (!indexes.length) return;
      let position = Math.max(0, indexes.indexOf(active));
      if (event.key === 'Home') position = 0;
      else if (event.key === 'End') position = indexes.length - 1;
      else if (wasOpen) position += ({ArrowDown: 1, ArrowUp: -1, PageDown: 10, PageUp: -10})[event.key];
      highlight(indexes[Math.max(0, Math.min(indexes.length - 1, position))]);
      return;
    }
    if (event.key.length === 1 && !event.ctrlKey && !event.metaKey && !event.altKey) {
      event.preventDefault();
      const now = Date.now();
      search = now - searchAt > 700 ? event.key : search + event.key;
      searchAt = now;
      if (!wasOpen) open();
      const index = options().findIndex(option => !option.disabled && option.textContent.toLocaleLowerCase().startsWith(search.toLocaleLowerCase()));
      if (index >= 0) highlight(index);
    }
  });
  trigger.addEventListener('blur', () => { if (!menu.hidden) commit(); });
  document.addEventListener('pointerdown', event => { if (!wrapper.contains(event.target)) close(); });
  select.addEventListener('change', sync);
  new MutationObserver(sync).observe(select, {childList: true, subtree: true, attributes: true, characterData: true});
  sync();
});
