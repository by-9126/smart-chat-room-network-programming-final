(() => {
  const $ = (selector) => document.querySelector(selector);
  const state = { socket: null, user: null, credentials: null, roomId: null, pending: new Map(), roomEpoch: 0,
    onlineTimer: null, beforeId: null, reconnectTimer: null, reconnectAttempts: 0, reconnectEnabled: true };
  const notice = (text = '', target = '#chat-notice') => { $(target).textContent = text; };

  const request = (type, roomId = null, payload = {}) => new Promise((resolve, reject) => {
    if (!state.socket || state.socket.readyState !== WebSocket.OPEN) return reject(new Error('Mất kết nối với máy chủ. Tải lại trang để kết nối lại.'));
    const requestId = crypto.randomUUID();
    const timeout = type === 'SUMMARY' || type === 'TRANSLATE' ? 30000 : 10000;
    const timer = setTimeout(() => { state.pending.delete(requestId); reject(new Error('Máy chủ chưa phản hồi. Thử lại sau.')); }, timeout);
    state.pending.set(requestId, { resolve, reject, timer });
    state.socket.send(JSON.stringify({ v: 1, type, requestId, ...(roomId == null ? {} : { roomId }), payload }));
  });

  const rejectPending = (reason) => {
    for (const [requestId, pending] of state.pending) {
      clearTimeout(pending.timer); pending.reject(new Error(reason)); state.pending.delete(requestId);
    }
  };

  const scheduleReconnect = () => {
    if (!state.reconnectEnabled || state.reconnectTimer != null) return;
    const delay = Math.min(15000, 500 * (2 ** Math.min(state.reconnectAttempts, 5)));
    state.reconnectAttempts++;
    $('#connection').classList.remove('connected'); $('#connection span').textContent = 'Đang kết nối lại…';
    state.reconnectTimer = setTimeout(() => { state.reconnectTimer = null; connect(); }, delay);
  };

  const restoreSession = async () => {
    if (!state.user || !state.credentials) { state.reconnectAttempts = 0; return; }
    const auth = await request('AUTH', null, state.credentials);
    state.user = auth.payload;
    $('#current-user').textContent = state.user.username;
    $('#user-avatar').textContent = state.user.username.slice(0, 1).toUpperCase();
    const roomId = state.roomId;
    if (roomId != null) {
      const epoch = state.roomEpoch;
      await request('JOIN_ROOM', roomId);
      if (state.roomEpoch === epoch && state.roomId === roomId) {
        // Merge persisted history into the current view; appendMessage deduplicates by messageId.
        await loadHistory(roomId, epoch, null, false);
        await refreshOnline(roomId, epoch);
      }
    } else {
      await loadRooms();
    }
    state.reconnectAttempts = 0;
    notice('Đã kết nối lại và đồng bộ lịch sử.');
  };

  const connect = () => {
    if (!state.reconnectEnabled || (state.socket && [WebSocket.CONNECTING, WebSocket.OPEN].includes(state.socket.readyState))) return;
    const scheme = location.protocol === 'https:' ? 'wss:' : 'ws:';
    const socket = new WebSocket(`${scheme}//${location.hostname}:8081`);
    state.socket = socket;
    socket.onopen = async () => {
      if (state.socket !== socket) return;
      $('#connection').classList.add('connected'); $('#connection span').textContent = 'Đã kết nối';
      try { await restoreSession(); }
      catch { if (state.socket === socket) socket.close(); }
    };
    socket.onclose = () => {
      if (state.socket !== socket) return;
      $('#connection').classList.remove('connected');
      rejectPending('Kết nối đã đóng. Đang thử kết nối lại.');
      scheduleReconnect();
    };
    socket.onerror = () => { if (state.socket === socket) $('#connection span').textContent = 'Lỗi kết nối'; };
    socket.onmessage = ({ data }) => {
      if (state.socket !== socket) return;
      let message; try { message = JSON.parse(data); } catch { return; }
      if (message.requestId && state.pending.has(message.requestId)) {
        const pending = state.pending.get(message.requestId); clearTimeout(pending.timer); state.pending.delete(message.requestId);
        if (message.type === 'ERROR') pending.reject(new Error(message.payload?.message || 'Yêu cầu không thành công.'));
        else pending.resolve(message);
      }
      if (message.type === 'MESSAGE' && message.roomId === state.roomId) appendMessage(message.payload);
      if (message.type === 'ONLINE_USERS' && message.roomId === state.roomId) renderOnline(message.payload.users || []);
      if (message.type === 'SYSTEM' && message.roomId === state.roomId) notice(message.payload?.text || 'Thông báo từ máy chủ.');
    };
  };

  const timeLabel = (value) => {
    const date = new Date(value); return Number.isNaN(date.getTime()) ? '' : date.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  };
  const appendMessage = (message) => {
    const id = String(message.messageId);
    if ([...$('#messages').children].some((item) => item.dataset.messageId === id)) return;
    const item = document.createElement('li'); item.className = 'message'; item.dataset.messageId = id;
    if (message.senderId === state.user?.userId) item.classList.add('mine');
    if (message.messageType === 'BOT') item.classList.add('bot');
    const mark = document.createElement('span'); mark.className = 'message-avatar';
    mark.textContent = (message.senderName || 'S').trim().slice(0, 1).toUpperCase(); mark.setAttribute('aria-hidden', 'true');
    const content = document.createElement('div'); content.className = 'message-content';
    const meta = document.createElement('div'); meta.className = 'message-meta';
    const name = document.createElement('strong'); name.textContent = message.senderName || 'System';
    const time = document.createElement('time'); time.textContent = timeLabel(message.createdAt); if (message.createdAt) time.dateTime = message.createdAt;
    const text = document.createElement('p'); text.textContent = message.content || '';
    meta.append(name, time); content.append(meta, text);
    if (message.messageType !== 'SYSTEM') {
      const translated = document.createElement('p'); translated.className = 'translation hidden'; translated.dataset.translation = '';
      const translate = document.createElement('button'); translate.type = 'button'; translate.className = 'translation-action';
      translate.textContent = 'Dịch'; translate.addEventListener('click', async () => {
        if (state.roomId == null) return;
        translate.disabled = true; translate.textContent = 'Đang dịch…';
        try {
          const result = await request('TRANSLATE', state.roomId, {
            messageId: Number(message.messageId), targetLanguage: $('#translate-target').value
          });
          if (result.roomId === state.roomId) {
            translated.textContent = `${result.payload.targetLanguage === 'vi' ? 'Tiếng Việt' : 'English'}: ${result.payload.text}`;
            translated.classList.remove('hidden');
          }
        } catch (error) { notice(error.message); }
        finally { translate.disabled = false; translate.textContent = 'Dịch'; }
      });
      content.append(translated, translate);
    }
    item.append(mark, content);
    const before = [...$('#messages').children].find((node) => Number(node.dataset.messageId) > Number(id));
    $('#messages').insertBefore(item, before || null);
    $('#empty-state').classList.add('hidden');
    const scroller = $('#message-scroller');
    if (scroller.scrollHeight - scroller.scrollTop - scroller.clientHeight < 140) scroller.scrollTop = scroller.scrollHeight;
  };

  const loadRooms = async () => {
    const response = await request('LIST_ROOMS'); const list = $('#rooms'); list.replaceChildren();
    const rooms = response.payload.rooms || [];
    if (!rooms.length) { const empty = document.createElement('li'); empty.className = 'room-empty'; empty.textContent = 'Chưa có phòng. Hãy tạo phòng đầu tiên.'; list.append(empty); return; }
    for (const room of rooms) {
      const row = document.createElement('li'); row.className = `room-item${room.roomId === state.roomId ? ' active' : ''}`;
      const button = document.createElement('button'); button.className = 'room-button'; button.type = 'button'; button.setAttribute('aria-current', room.roomId === state.roomId ? 'page' : 'false');
      const icon = document.createElement('span'); icon.className = 'room-icon'; icon.textContent = '#'; icon.setAttribute('aria-hidden', 'true');
      const name = document.createElement('span'); name.className = 'room-name'; name.textContent = room.name;
      button.append(icon, name); button.addEventListener('click', () => joinRoom(room.roomId, room.name)); row.append(button); list.append(row);
    }
  };

  const renderOnline = (users) => {
    const list = $('#online-users'); list.replaceChildren(); $('#online-count').textContent = String(users.length);
    $('#people-hint').classList.toggle('hidden', users.length > 0);
    for (const user of users) {
      const row = document.createElement('li'); row.className = 'person';
      const avatar = document.createElement('span'); avatar.className = 'avatar'; avatar.textContent = (user.username || '?').slice(0, 1).toUpperCase();
      const name = document.createElement('span'); name.className = 'person-name'; name.textContent = user.username;
      const dot = document.createElement('i'); dot.className = 'online-dot'; dot.setAttribute('aria-label', 'Trực tuyến');
      row.append(avatar, name, dot); list.append(row);
    }
  };

  const refreshOnline = async (roomId, epoch) => {
    try { const response = await request('ONLINE_USERS', roomId); if (state.roomEpoch === epoch) renderOnline(response.payload.users || []); }
    catch (error) { if (state.roomEpoch === epoch) notice(error.message); }
  };

  const joinRoom = async (roomId, name) => {
    const epoch = ++state.roomEpoch; clearInterval(state.onlineTimer); notice();
    try {
      await request('JOIN_ROOM', roomId);
      if (state.roomEpoch !== epoch) return;
      if (state.roomId !== roomId) $('#content').value = '';
      $('#empty-state h2').textContent = 'Phòng chưa có tin nhắn';
      $('#empty-state p').textContent = 'Gửi lời chào hoặc hỏi @bot để bắt đầu.';
      state.roomId = roomId; state.beforeId = null; $('#room-title').textContent = name;
      $('#messages').replaceChildren(); $('#empty-state').classList.remove('hidden');
      $('#content').disabled = false; $('#content').placeholder = `Nhắn vào #${name}`; $('#send').disabled = false;
      $('#summary').disabled = false; $('#translate-target').disabled = false;
      $('#leave').classList.remove('hidden'); $('#load-older').classList.add('hidden'); $('#message-scroller').scrollTop = 0;
      await loadHistory(roomId, epoch, null, true); await loadRooms(); await refreshOnline(roomId, epoch);
      clearInterval(state.onlineTimer); state.onlineTimer = setInterval(() => refreshOnline(roomId, epoch), 15000);
      if (state.roomEpoch === epoch && matchMedia('(pointer:fine)').matches) $('#content').focus();
    } catch (error) { if (state.roomEpoch === epoch) notice(error.message); }
  };

  const loadHistory = async (roomId, epoch, beforeId, replace = false) => {
    const scroller = $('#message-scroller'); const previousHeight = scroller.scrollHeight;
    const response = await request('HISTORY', roomId, { limit: 30, ...(beforeId == null ? {} : { beforeId }) });
    if (state.roomEpoch !== epoch || state.roomId !== roomId) return;
    if (replace) $('#messages').replaceChildren();
    (response.payload.messages || []).forEach(appendMessage);
    state.beforeId = response.payload.nextBeforeId;
    $('#load-older').classList.toggle('hidden', !response.payload.hasMore);
    if (response.payload.messages?.length) $('#empty-state').classList.add('hidden');
    if (replace) scroller.scrollTop = scroller.scrollHeight;
    if (beforeId != null) scroller.scrollTop += scroller.scrollHeight - previousHeight;
  };

  let registering = false;
  const showPassword = (visible) => {
    $('#password').type = visible ? 'text' : 'password';
    $('#reveal').setAttribute('aria-pressed', String(visible));
  };
  $('#reveal').addEventListener('click', () => showPassword($('#password').type === 'password'));
  const setAuthMode = (create) => {
    registering = create;
    showPassword(false);
    $('#auth-form h1').textContent = create ? 'Tạo tài khoản' : 'Chào bạn trở lại!';
    $('#intro').textContent = create ? 'Tên gồm 3–32 chữ cái không dấu, số hoặc dấu gạch dưới. Mật khẩu tối thiểu 8 ký tự.' : 'Đăng nhập để tiếp tục trò chuyện.';
    $('#password').autocomplete = create ? 'new-password' : 'current-password';
    $('#submit-auth').textContent = create ? 'Tạo tài khoản' : 'Đăng nhập';
    $('.switch span').textContent = create ? 'Đã có tài khoản?' : 'Chưa có tài khoản?';
    $('#register').textContent = create ? 'Đăng nhập' : 'Đăng ký';
    notice('', '#auth-notice');
  };
  $('#register').addEventListener('click', () => setAuthMode(!registering));
  $('#auth-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    const button = $('#submit-auth');
    if (button.disabled) return;
    const credentials = { username: $('#username').value, password: $('#password').value };
    button.disabled = $('#register').disabled = true;
    button.textContent = registering ? 'Đang tạo tài khoản…' : 'Đang đăng nhập…';
    notice('', '#auth-notice');
    try {
      if (registering) {
        await request('REGISTER', null, credentials);
        setAuthMode(false);
        notice('Đã tạo tài khoản. Bạn có thể đăng nhập ngay.', '#auth-notice');
        return;
      }
      const result = await request('AUTH', null, credentials);
      state.credentials = credentials;
      state.user = result.payload;
      $('#current-user').textContent = state.user.username;
      $('#user-avatar').textContent = state.user.username.slice(0, 1).toUpperCase();
      $('#auth').classList.add('hidden'); $('#chat').classList.remove('hidden');
      $('#auth-form').reset(); showPassword(false); notice();
      try { await loadRooms(); } catch (error) { notice(error.message); }
    } catch (error) { notice(error.message, '#auth-notice'); }
    finally {
      button.disabled = $('#register').disabled = false;
      button.textContent = registering ? 'Tạo tài khoản' : 'Đăng nhập';
    }
  });
  $('#refresh').addEventListener('click', () => loadRooms().catch((error) => notice(error.message)));
  $('#create-form').addEventListener('submit', async (event) => {
    event.preventDefault(); const name = $('#room-name').value.trim();
    try { const response = await request('CREATE_ROOM', null, { name }); $('#room-name').value = ''; await loadRooms(); await joinRoom(response.payload.roomId, name); }
    catch (error) { notice(error.message); }
  });
  const resetRoom = () => {
    $('#content').value = '';
    $('#empty-state h2').textContent = 'Chọn một phòng để bắt đầu';
    $('#empty-state p').textContent = 'Bạn cũng có thể tạo phòng mới.';
    $('#messages').replaceChildren(); $('#empty-state').classList.remove('hidden'); $('#room-title').textContent = 'Chọn một phòng';
    $('#content').disabled = true; $('#content').placeholder = 'Chọn phòng trước khi gửi tin nhắn'; $('#send').disabled = true;
    $('#summary').disabled = true; $('#translate-target').disabled = true;
    $('#leave').classList.add('hidden'); $('#load-older').classList.add('hidden'); renderOnline([]);
  };
  $('#leave').addEventListener('click', async () => {
    if (state.roomId == null) return;
    const roomId = state.roomId; ++state.roomEpoch;
    try { await request('LEAVE_ROOM', roomId); state.roomId = null; state.beforeId = null; clearInterval(state.onlineTimer);
      resetRoom(); await loadRooms(); notice();
    } catch (error) { notice(error.message); }
  });
  $('#load-older').addEventListener('click', async () => {
    if (state.roomId == null || state.beforeId == null) return;
    const roomId = state.roomId; const epoch = state.roomEpoch;
    try { await loadHistory(roomId, epoch, state.beforeId); } catch (error) { notice(error.message); }
  });
  $('#chat-form').addEventListener('submit', async (event) => {
    event.preventDefault(); const content = $('#content').value;
    if ($('#send').disabled || !content.trim() || state.roomId == null) return;
    $('#send').disabled = true;
    try { await request('CHAT', state.roomId, { content }); if ($('#content').value === content) $('#content').value = ''; notice(); }
    catch (error) { notice(error.message); }
    finally { $('#send').disabled = state.roomId == null; }
  });
  $('#summary').addEventListener('click', async () => {
    const roomId = state.roomId;
    if (roomId == null) return;
    $('#summary').disabled = true;
    try {
      const result = await request('SUMMARY', roomId);
      if (state.roomId === roomId) { $('#summary-text').textContent = result.payload.text; $('#summary-dialog').showModal(); }
    } catch (error) { notice(error.message); }
    finally { $('#summary').disabled = state.roomId == null; }
  });
  $('#close-summary').addEventListener('click', () => $('#summary-dialog').close());
  $('#content').addEventListener('keydown', (event) => {
    if (!event.isComposing && event.key === 'Enter' && !event.shiftKey) { event.preventDefault(); $('#chat-form').requestSubmit(); }
  });
  $('#logout').addEventListener('click', async () => {
    try { await request('LOGOUT'); } catch { /* the server may already have disconnected */ }
    state.credentials = null; state.user = null; state.roomId = null; state.roomEpoch++;
    if (state.reconnectTimer != null) { clearTimeout(state.reconnectTimer); state.reconnectTimer = null; }
    state.reconnectAttempts = 0;
    rejectPending('Đã đăng xuất.');
    clearInterval(state.onlineTimer);
    if ($('#summary-dialog').open) $('#summary-dialog').close();
    $('#chat').classList.add('hidden'); $('#auth').classList.remove('hidden'); $('#auth-form').reset(); $('#rooms').replaceChildren();
    resetRoom(); $('#create-form').reset(); setAuthMode(false);
    if (!state.socket || state.socket.readyState === WebSocket.CLOSED) connect();
  });
  connect();
})();
