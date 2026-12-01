'use strict';
window.StudioPosition = (() => {
 const limit = 24;
 const key = username => 'guanke-studio-position:' + username;
 const number = (value, maximum = Number.MAX_SAFE_INTEGER) =>
  Number.isSafeInteger(value) && value >= 0 && value <= maximum ? value : 0;
 const scope = (view, group, lesson) => JSON.stringify([view, group, view === 'members' ? '' : lesson]);
 function entries(username) {
  try {
   const data = JSON.parse(sessionStorage.getItem(key(username)));
   return Array.isArray(data) ? data.filter(item => Array.isArray(item) && item.length === 2) : [];
  } catch {
   return [];
  }
 }
 function read(username, context) {
  const saved = entries(username).find(([id]) => id === context)?.[1];
  return {
   page: number(saved?.page, 400),
   top: number(saved?.top),
   listTop: number(saved?.listTop),
   historyTop: number(saved?.historyTop),
   historyOpen: saved?.historyOpen === true
  };
 }
 function write(username, context, position) {
  try {
   const recent = entries(username).filter(([id]) => id !== context).slice(0, limit - 1);
   sessionStorage.setItem(key(username), JSON.stringify([[context, position], ...recent]));
  } catch {
   // State is optional when tab storage is unavailable.
  }
 }
 function lesson(username, group, choices) {
  const candidates = new Map(choices.map(item => [scope('report', group, String(item.id)), String(item.id)]));
  const memberScope = scope('members', group);
  for(const [id, position] of entries(username)){
   const remembered=id===memberScope?scope('report',group,position?.lesson):id;
   if(candidates.has(remembered))return candidates.get(remembered);
  }
  return '';
 }
 return {scope, read, write, lesson};
})();
