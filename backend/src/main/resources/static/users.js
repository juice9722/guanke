const csrfToken = document.querySelector('meta[name=csrf-token]').content;
const csrfHeader = document.querySelector('meta[name=csrf-header]').content;
const message = document.querySelector('#user-message');
let page = 0;
let query = '';
let busy = false;
let pendingUser;
let pendingState;
async function request(path, body) {
  return RequestDeadline.run(async signal => {
    const response = await fetch('/ui/users' + path, {method: body ? 'POST' : 'GET', signal,
      headers: {[csrfHeader]: csrfToken, 'Content-Type': 'application/json'},
      body: body ? JSON.stringify(body) : undefined});
    if (response.redirected) { location.href = response.url; throw new Error('请重新登录'); }
    const data = await response.json().catch(error => {
      if (signal.aborted) throw error;
      return {};
    });
    if (!response.ok) throw new Error(data.message || `请求失败 (${response.status})`);
    return data;
  }, 20000, '连接超时，请检查网络后重试。');
}
async function action(work, errorTarget = message) {
  if (busy) return;
  busy = true;
  document.querySelectorAll('button').forEach(button => button.disabled = true);
  errorTarget.hidden = false;
  errorTarget.textContent = '';
  try { await work(); } catch (error) { errorTarget.textContent = error.message; }
  finally { busy = false; document.querySelectorAll('button').forEach(button => {
    button.disabled = button.dataset.unavailable === 'true';
  }); }
}
async function load(requestedPage) {
  const data = await request(`?query=${encodeURIComponent(query)}&page=${requestedPage}`);
  page = data.page;
  const rows = document.querySelector('#user-rows');
  rows.replaceChildren();
  for (const user of data.items) {
    const row = rows.insertRow();
    [user.username, user.realName || '—', user.role === 'ADMIN' ? '管理员' : user.role === 'TEACHER' ? '教师' : '学生', new Date(user.createdAt).toLocaleString()]
      .forEach(value => row.insertCell().textContent = value);
    const stateCell = row.insertCell();
    if (user.role === 'STUDENT' || user.role === 'TEACHER') {
      const toggle = document.createElement('button');
      toggle.type = 'button';
      toggle.className = 'state-toggle';
      toggle.setAttribute('role', 'switch');
      toggle.setAttribute('aria-checked', String(user.enabled));
      toggle.setAttribute('aria-label', `${user.username} 的启用状态`);
      toggle.onclick = () => {
        pendingState = {user, toggle};
        document.querySelector('#state-heading').textContent = `确认${user.enabled ? '停用' : '启用'} ${user.username}？`;
        const role = user.role === 'TEACHER' ? '教师' : '学生';
        document.querySelector('#state-description').textContent = user.enabled ? `停用后，该${role}将退出登录，原有记录会保留。` : `启用后，该${role}可以重新登录。`;
        document.querySelector('#state-error').textContent = '';
        stateDialog.showModal();
      };
      stateCell.append(toggle);
    } else {
      const status = document.createElement('span');
      status.className = user.enabled ? 'account-state enabled' : 'account-state disabled';
      status.textContent = user.enabled ? '已启用' : '已停用';
      stateCell.append(status);
    }
    const cell = row.insertCell();
    if (user.role !== 'ADMIN') {
      const reset = document.createElement('button'); reset.type = 'button'; reset.className = 'btn btn-outline-primary';
      reset.textContent = '重置密码'; reset.onclick = () => {
        pendingUser = user; document.querySelector('#reset-account').textContent = user.username;
        document.querySelector('#reset-name').textContent = user.realName || '—';
        document.querySelector('#reset-error').textContent = ''; document.querySelector('#reset-password').showModal();
      }; cell.append(reset);
    }
    if (user.role === 'ADMIN') cell.textContent = '—';
  }
  if (!data.items.length) { const cell = rows.insertRow().insertCell(); cell.colSpan = 6; cell.className = 'empty'; cell.textContent = '没有匹配的账号'; }
  document.querySelector('#user-total').textContent = `${data.totalElements} 个账号`;
  document.querySelector('#user-page').textContent = `第 ${page + 1} / ${Math.max(1, data.totalPages)} 页`;
  document.querySelector('#user-previous').dataset.unavailable = String(page === 0);
  document.querySelector('#user-next').dataset.unavailable = String(page + 1 >= data.totalPages);
}
document.querySelector('#user-previous').onclick = () => action(() => load(page - 1));
document.querySelector('#user-next').onclick = () => action(() => load(page + 1));
document.querySelector('#search-users').onsubmit = event => { event.preventDefault(); action(() => {
  query = new FormData(event.target).get('query').trim(); return load(0);
}); };
const createDialog = document.querySelector('#create-user');
document.querySelector('#add-user').onclick = () => { document.querySelector('#create-error').textContent = ''; createDialog.showModal(); };
document.querySelector('#close-user').onclick = () => createDialog.close();
createDialog.addEventListener('close', () => document.querySelector('#create-user-form').reset());
document.querySelector('#create-user-form').onsubmit = event => { event.preventDefault(); action(async () => {
  await request('', Object.fromEntries(new FormData(event.target)));
  createDialog.close(); await load(0); message.textContent = '学生账号已创建。';
}, document.querySelector('#create-error')); };
const stateDialog = document.querySelector('#change-state');
document.querySelector('#close-state').onclick = () => stateDialog.close();
stateDialog.addEventListener('cancel', event => { if (busy) event.preventDefault(); });
document.querySelector('#change-state-form').onsubmit = async event => {
  event.preventDefault();
  if (busy || !pendingState) return;
  const {user, toggle} = pendingState;
  const enabled = !user.enabled;
  await action(async () => {
    await request(`/${encodeURIComponent(user.username)}/state`, {enabled});
    user.enabled = enabled;
    toggle.setAttribute('aria-checked', String(enabled));
    stateDialog.close();
  }, document.querySelector('#state-error'));
  if (!stateDialog.open) toggle.focus();
};

const invitations = document.querySelector('#teacher-invitations');
const inviteFeedback = document.querySelector('#invitation-feedback');
const issuedCode = document.querySelector('#issued-code');
const issuedPanel = document.querySelector('#issued-invitation');
const issuedHome = document.querySelector('#issued-invitation-home');
const copyFeedback = document.querySelector('#invite-copy-feedback');
const invitationRows = document.querySelector('#invitation-rows');
const invitationEmpty = document.querySelector('#invitation-empty');
const invitationStatus = {ACTIVE:'可使用', USED:'已使用', REVOKED:'已撤销', EXPIRED:'已过期'};
let displayedInvitation = null;
function clearIssuedCode() {
  issuedCode.value = '';
  issuedPanel.hidden = true;
  copyFeedback.textContent = '';
  issuedHome.append(issuedPanel);
  displayedInvitation = null;
}
function showIssuedCode(issued, container = issuedHome) {
  container.append(issuedPanel);
  displayedInvitation = issued.id;
  issuedCode.value = issued.code;
  copyFeedback.textContent = '';
  issuedPanel.hidden = false;
}
async function loadInvitations() {
  const data = await request('/teacher-invitations');
  if (issuedPanel.parentNode !== issuedHome
      || (displayedInvitation && !data.some(item => item.id === displayedInvitation && item.status === 'ACTIVE'))) {
    clearIssuedCode();
  }
  invitationRows.replaceChildren();
  invitationEmpty.hidden = data.length > 0;
  for (const invitation of data) {
    const row = document.createElement('li');
    const heading = document.createElement('strong');
    heading.textContent = invitationStatus[invitation.status];
    const dates = document.createElement('p');
    dates.textContent = `签发 ${new Date(invitation.createdAt).toLocaleString()} · ${invitation.issuedBy}`;
    const expires = document.createElement('p');
    expires.textContent = `到期 ${new Date(invitation.expiresAt).toLocaleString()}`;
    row.append(heading, dates, expires);
    if (invitation.status === 'ACTIVE') {
      const operation = document.createElement('div');
      operation.className = 'invitation-actions';
      if (invitation.copyable) {
        const reveal = document.createElement('button');
        reveal.type = 'button'; reveal.className = 'btn btn-outline-primary'; reveal.textContent = '查看邀请码';
        reveal.onclick = () => action(async () => {
          clearIssuedCode();
          const issued = await request(`/teacher-invitations/${encodeURIComponent(invitation.id)}/reveal`, {});
          showIssuedCode(issued, row);
          issuedPanel.scrollIntoView({block: 'nearest'});
          issuedCode.focus({preventScroll: true});
          issuedCode.select();
        }, inviteFeedback);
        operation.append(reveal);
      } else if (invitation.id !== displayedInvitation) {
        const hint = document.createElement('p');
        hint.textContent = '无法再次查看原码';
        row.append(hint);
      }
      const revoke = document.createElement('button');
      revoke.type = 'button'; revoke.className = 'btn btn-outline-primary'; revoke.textContent = '撤销';
      revoke.onclick = () => action(async () => {
        await request(`/teacher-invitations/${encodeURIComponent(invitation.id)}/revoke`, {});
        if (displayedInvitation === invitation.id) clearIssuedCode();
        await loadInvitations();
        inviteFeedback.textContent = '邀请码已撤销。';
      }, inviteFeedback);
      operation.append(revoke);
      row.append(operation);
    }
    invitationRows.append(row);
  }
}
document.querySelector('#invite-teacher').onclick = () => {
  invitationRows.replaceChildren();
  invitationEmpty.hidden = true;
  invitations.showModal();
  action(loadInvitations, inviteFeedback);
};
document.querySelector('#close-invitations').onclick = () => invitations.close();
invitations.addEventListener('cancel', event => { if (busy) event.preventDefault(); });
invitations.addEventListener('close', clearIssuedCode);
document.querySelector('#issue-invitation').onclick = () => action(async () => {
  const issued = await request('/teacher-invitations', {});
  showIssuedCode(issued);
  issuedPanel.scrollIntoView({block: 'nearest'});
  inviteFeedback.textContent = '邀请码已生成，请复制后发给教师。';
  await loadInvitations();
}, inviteFeedback);
document.querySelector('#copy-invitation').onclick = async () => {
  const code = issuedCode.value;
  if (!code) return;
  // Embedded browsers may block the clipboard API but allow copying a selection during the click.
  issuedCode.focus();
  issuedCode.select();
  let copied = false;
  try { copied = document.execCommand('copy'); } catch { /* Try the clipboard API below. */ }
  if (!copied) {
    try {
      await navigator.clipboard.writeText(code);
      copied = true;
    } catch { /* Leave the code selected for manual copying. */ }
  }
  if (issuedCode.value === code) {
    copyFeedback.textContent = copied ? '已复制。' : '请长按邀请码，点系统菜单的「复制」。';
  }
};
action(() => load(0));

document.querySelector('#cancel-reset').onclick = () => document.querySelector('#reset-password').close();
document.querySelector('#reset-password').addEventListener('close', () => document.querySelector('#reset-password-form').reset());
document.querySelector('#reset-password-form').onsubmit = event => {
  event.preventDefault(); action(async () => {
    const data = Object.fromEntries(new FormData(event.target));
    if (data.temporaryPassword !== data.confirmPassword) throw new Error('两次输入的临时密码不一致');
    await request(`/${encodeURIComponent(pendingUser.username)}/password-reset`, {
      operatorPassword: data.operatorPassword, temporaryPassword: data.temporaryPassword, identityConfirmed: data.identityConfirmed === 'on'});
    document.querySelector('#reset-password').close(); message.textContent = '密码已重置；本人登录后须修改临时密码。';
  }, document.querySelector('#reset-error'));
};
