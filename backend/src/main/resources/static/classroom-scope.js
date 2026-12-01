/* Store only selection IDs, scoped to the signed-in account and browser tab. */
window.ClassroomScope = {
  read(username) {
    try { return JSON.parse(sessionStorage.getItem('classroom-scope:' + username)) || {}; }
    catch { return {}; }
  },
  write(username, group, lesson) {
    try { sessionStorage.setItem('classroom-scope:' + username, JSON.stringify({group: String(group || ''), lesson: String(lesson || '')})); }
    catch { /* Selection still works when browser storage is unavailable. */ }
  },
  select(items, preferred) {
    return items.some(item => String(item.id) === String(preferred)) ? String(preferred) : String(items[0]?.id || '');
  }
};
