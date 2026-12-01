'use strict';
// Resolve navigation before chart scripts and data requests can delay the first view.
window.StudioNavigation = (() => {
 const titles = {report: '反馈报告', members: '班级与课堂'};
 function current() { return location.hash === '#members' ? 'members' : 'report'; }
 function select(requested) {
  const view = requested === 'members' ? 'members' : 'report';
  document.querySelectorAll('[data-view]').forEach(link => {
   const active = link.dataset.view === view;
   link.classList.toggle('active', active);
   if (active) link.setAttribute('aria-current', 'page');
   else link.removeAttribute('aria-current');
  });
  document.title = titles[view] + ' · 观课';
  return view;
 }
 select(current());
 return {current, select};
})();
