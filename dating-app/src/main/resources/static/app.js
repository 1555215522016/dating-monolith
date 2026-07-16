/* ============================================================
   AI Chat V2 — 前端逻辑
   ------------------------------------------------------------
   覆盖模块：
     · 登录 / 注册（/api/auth/*）
     · 在线心跳（/api/presence/heartbeat）
     · DH 会话列表（match.listMatches 派生 + 手动添加）
     · 聊天发送（POST /api/ai/chat）+ HTTP 轮询（GET /api/ai/messages）
     · 同步调试（POST /api/agent/run，跳过阅读窗、返回 traceId）
     · 轨迹观察窗（GET /api/trace/{traceId}）
     · 通用 RPC 调试台（POST /api/rpc/{service}/{method}）
   ============================================================ */

/* ---------------- 基础工具 ---------------- */

const $ = (sel, root = document) => root.querySelector(sel);
const $$ = (sel, root = document) => Array.from(root.querySelectorAll(sel));

const esc = (v) => String(v ?? '')
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&#39;');

const store = {
    get token() { return localStorage.getItem('yjx.token') || ''; },
    set token(v) { v ? localStorage.setItem('yjx.token', v) : localStorage.removeItem('yjx.token'); },
    get userId() { return localStorage.getItem('yjx.uid') || ''; },
    set userId(v) { v ? localStorage.setItem('yjx.uid', String(v)) : localStorage.removeItem('yjx.uid'); },
    /** 会话对象按账号隔离，避免换号后看到上一个账号添加的对话。 */
    get peers() {
        const uid = this.userId;
        if (!uid) return [];
        try {
            const raw = JSON.parse(localStorage.getItem(`yjx.peers:${uid}`) || '[]');
            return Array.isArray(raw) ? raw.map(String) : [];
        } catch { return []; }
    },
    set peers(v) {
        const uid = this.userId;
        if (!uid) return;
        localStorage.setItem(`yjx.peers:${uid}`, JSON.stringify((v || []).map(String)));
    },
    get syncMode() { return localStorage.getItem('yjx.syncMode') === '1'; },
    set syncMode(v) { localStorage.setItem('yjx.syncMode', v ? '1' : '0'); },
    get imgBase() { return localStorage.getItem('yjx.imgBase') || ''; },
    set imgBase(v) { localStorage.setItem('yjx.imgBase', (v || '').trim()); },
};

const me = { id: 0, profile: null };

function timeAgo(ms) {
    const t = Number(ms) || 0;
    if (!t) return '—';
    const diff = Date.now() - t;
    if (diff < 0) return '刚刚';
    const m = Math.floor(diff / 60000);
    if (m < 1) return '刚刚';
    if (m < 60) return `${m} 分钟前`;
    const h = Math.floor(m / 60);
    if (h < 24) return `${h} 小时前`;
    const d = Math.floor(h / 24);
    if (d < 30) return `${d} 天前`;
    return new Date(t).toLocaleDateString('zh-CN');
}

/** 兼容 epoch 毫秒 / ISO 串 / "yyyy-MM-dd HH:mm:ss"（UTC）。 */
function toMs(v) {
    if (v == null || v === '') return 0;
    if (typeof v === 'number') return v;
    const s = String(v).trim();
    if (/^\d+$/.test(s)) return Number(s);
    if (/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}/.test(s)) {
        return new Date(s.replace(' ', 'T') + 'Z').getTime() || 0;
    }
    return new Date(s).getTime() || 0;
}

function fmtTime(v) {
    const t = toMs(v);
    if (!t) return '—';
    const d = new Date(t);
    const pad = (n) => String(n).padStart(2, '0');
    return `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

function fmtClock(v) {
    const t = toMs(v);
    if (!t) return '';
    const d = new Date(t);
    const pad = (n) => String(n).padStart(2, '0');
    return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function sleep(ms) { return new Promise((r) => setTimeout(r, ms)); }

/* ---------------- 通知 ---------------- */

const TOAST_ICON = { ok: '✓', err: '!', info: '♡' };

function toast(kind, title, message, ttl = 3600) {
    const host = $('#toasts');
    if (!host) return;
    const node = document.createElement('div');
    node.className = `toast toast-${kind}`;
    node.innerHTML = `
        <div class="toast-icon">${TOAST_ICON[kind] || '·'}</div>
        <div class="toast-body">
            <strong>${esc(title)}</strong>
            ${message ? `<p>${esc(message)}</p>` : ''}
        </div>
        <div class="toast-bar" style="animation-duration:${ttl}ms"></div>`;
    host.appendChild(node);
    const kill = () => {
        node.classList.add('out');
        setTimeout(() => node.remove(), 360);
    };
    const timer = setTimeout(kill, ttl);
    node.addEventListener('click', () => { clearTimeout(timer); kill(); });
}

const notifyOk = (t, m) => toast('ok', t, m);
const notifyErr = (t, m) => toast('err', t, m, 4800);
const notifyInfo = (t, m) => toast('info', t, m);

/* ---------------- Modal ---------------- */

function openModal(html, { onMount } = {}) {
    closeModal();
    const root = $('#modal-root');
    const wrap = document.createElement('div');
    wrap.className = 'modal-backdrop';
    wrap.innerHTML = `<div class="modal">${html}</div>`;
    wrap.addEventListener('click', (e) => { if (e.target === wrap) closeModal(); });
    root.appendChild(wrap);
    if (onMount) onMount(wrap);
    return wrap;
}

function closeModal() {
    const root = $('#modal-root');
    if (root) root.innerHTML = '';
}

function bindModalClose(scope = document) {
    $$('[data-close]', scope).forEach((b) => b.addEventListener('click', closeModal));
}

/* ---------------- HTTP ---------------- */

class ApiError extends Error {
    constructor(message, { code, status } = {}) {
        super(message);
        this.code = code;
        this.status = status;
    }
}

async function rawFetch(path, { method = 'GET', body, auth = true } = {}) {
    const headers = {};
    if (auth && store.token) headers.Authorization = `Bearer ${store.token}`;
    if (body !== undefined) headers['Content-Type'] = 'application/json';

    let res;
    try {
        res = await fetch(path, {
            method,
            headers,
            body: body === undefined ? undefined : JSON.stringify(body),
        });
    } catch {
        throw new ApiError('无法连接后端，请确认 dating-app 已启动（默认 8080）', { status: 0 });
    }

    if (res.status === 204) return null;

    const text = await res.text();
    let data = null;
    if (text) {
        try { data = JSON.parse(text); } catch { data = { raw: text }; }
    }

    if (res.status === 401) {
        handleLogout(true);
        throw new ApiError('登录已失效，请重新登录', { status: 401, code: 401 });
    }
    if (!res.ok) {
        const msg = (data && (data.error || data.message)) || `HTTP ${res.status}`;
        throw new ApiError(msg, { status: res.status, code: data && data.code });
    }
    return data;
}

/** gRPC-over-HTTP 桥。post-service 的业务错误走 base.code，需额外判一次。
 *  proto3 的 0 值在 JSON 中会被省略，所以 base 可能为 {} 或缺失。 */
async function rpc(service, method, body = {}) {
    const data = await rawFetch(`/api/rpc/${service}/${method}`, { method: 'POST', body }) || {};
    const base = data.base;
    const code = Number(base && base.code != null ? base.code : 0);
    if (Number.isFinite(code) && code !== 0) {
        throw new ApiError((base && base.message) || `业务错误 ${code}`, { code });
    }
    return data;
}

/* ---------------- 资料缓存 ---------------- */

const profileCache = new Map();

async function fetchProfiles(ids) {
    const list = [...new Set(ids.map(String).filter(Boolean))];
    const need = list.filter((id) => !profileCache.has(id));
    if (need.length) {
        try {
            const res = await rpc('user', 'batchGetProfile', { targetUserIds: need });
            (res.profiles || []).forEach((p) => profileCache.set(String(p.userId), p));
            need.forEach((id) => { if (!profileCache.has(id)) profileCache.set(id, null); });
        } catch (e) {
            console.warn('batchGetProfile failed', e);
        }
    }
    return list.map((id) => profileCache.get(id) || null);
}

async function fetchProfile(id) {
    const key = String(id);
    if (profileCache.has(key)) return profileCache.get(key);
    try {
        const res = await rpc('user', 'getProfile', { targetUserId: key });
        if (res.profile) {
            profileCache.set(key, res.profile);
            return res.profile;
        }
    } catch (e) {
        console.warn('getProfile failed', id, e);
    }
    profileCache.set(key, null);
    return null;
}

function displayName(profile, fallbackId) {
    if (profile && profile.nickname) return profile.nickname;
    return `DH #${fallbackId}`;
}

function initialOf(profile) {
    return profile && profile.nickname ? profile.nickname.trim().slice(0, 1) : '♡';
}

/** 服务端 ProtoMapper 把 object_key 同时塞进 *_url 和 *_key，所以 *_url 未必是完整 URL。
 *  这里只在真的是 http(s) 时才直接用，否则按 imgBase + key 拼接，两者都没有则退化为首字。 */
function avatarUrlOf(profile) {
    const a = profile && profile.avatar;
    if (!a) return '';
    const candidates = [a.midUrl, a.minUrl, a.originalUrl, a.midKey, a.minKey, a.originalKey];
    for (const raw of candidates) {
        if (!raw) continue;
        if (/^https?:\/\//i.test(raw)) return raw;
        const base = store.imgBase.replace(/\/+$/, '');
        if (base) return `${base}/${String(raw).replace(/^\/+/, '')}`;
        return '';
    }
    return '';
}

function avatarHtml(profile) {
    const url = avatarUrlOf(profile);
    if (url) return `<span class="mini-avatar"><img src="${esc(url)}" alt=""></span>`;
    return `<span class="mini-avatar">${esc(initialOf(profile))}</span>`;
}

/* ---------------- 全局状态 ---------------- */

const chatState = {
    peers: [],                 // string[] DH user ids
    activeId: '',
    messages: new Map(),       // peerId -> [{key, fromMe, content, at, pending?}]
    lastId: new Map(),         // peerId -> afterId
    polling: null,
    sending: false,
    syncMode: false,
};

let heartbeatTimer = null;

function startHeartbeat() {
    stopHeartbeat();
    const beat = () => rawFetch('/api/presence/heartbeat', { method: 'POST' }).catch(() => {});
    beat();
    heartbeatTimer = setInterval(beat, 30000);
}

function stopHeartbeat() {
    if (heartbeatTimer) clearInterval(heartbeatTimer);
    heartbeatTimer = null;
}

/* ---------------- 登录 ---------------- */

let authMode = 'login';

function bindAuth() {
    $$('[data-auth-tab]').forEach((tab) => {
        tab.addEventListener('click', () => {
            authMode = tab.dataset.authTab;
            $$('[data-auth-tab]').forEach((t) => t.classList.toggle('active', t === tab));
            $('#auth-title').textContent = authMode === 'login' ? '进入你的空间' : '创建你的账号';
            $('#auth-sub').textContent = authMode === 'login'
                ? '使用手机号和密码登录，或注册一个新账号。'
                : '注册后即可与数字人开始对话。';
            $('#auth-submit').textContent = authMode === 'login' ? '登录' : '注册';
            $('#auth-password').autocomplete = authMode === 'login' ? 'current-password' : 'new-password';
        });
    });
    $('#auth-form').addEventListener('submit', doAuth);
}

async function doAuth(e) {
    e.preventDefault();
    const phone = $('#auth-phone').value.trim();
    const password = $('#auth-password').value;
    const btn = $('#auth-submit');

    if (!phone || password.length < 6) {
        notifyErr('信息不完整', '请填写手机号，密码至少 6 位');
        return;
    }

    btn.disabled = true;
    btn.textContent = authMode === 'login' ? '登录中…' : '注册中…';
    try {
        const data = await rawFetch(`/api/auth/${authMode}`, {
            method: 'POST',
            auth: false,
            body: { phone, password },
        });
        store.token = data.token;
        store.userId = data.userId;
        me.id = Number(data.userId);
        me.profile = null;
        profileCache.clear();
        notifyOk(authMode === 'login' ? '欢迎回来' : '账号已创建', '正在载入会话…');
        await enterApp();
    } catch (err) {
        notifyErr(authMode === 'login' ? '登录失败' : '注册失败', err.message);
    } finally {
        btn.disabled = false;
        btn.textContent = authMode === 'login' ? '登录' : '注册';
    }
}

function handleLogout(silent) {
    stopHeartbeat();
    stopPolling();
    store.token = '';
    store.userId = '';
    me.id = 0;
    me.profile = null;
    profileCache.clear();
    chatState.peers = [];
    chatState.activeId = '';
    chatState.messages.clear();
    chatState.lastId.clear();
    $('#shell').classList.add('hidden');
    $('#auth-screen').classList.remove('hidden');
    if (!silent) notifyInfo('已退出登录', '下次见');
}

/* ---------------- 启动 ---------------- */

async function boot() {
    bindAuth();
    bindShell();

    const paintPresence = (state, text) => {
        const dot = $('#presence-dot');
        const label = $('#presence-text');
        if (dot) dot.className = `dot ${state}`;
        if (label) label.textContent = text;
    };

    try {
        if (!store.token) throw new ApiError('no token', { status: 401 });
        // 心跳即鉴权探针：204 = token 有效
        await rawFetch('/api/presence/heartbeat', { method: 'POST' });
        me.id = Number(store.userId) || 0;
        paintPresence('live', '在线');
        await enterApp();
    } catch (e) {
        handleLogout(true);
        paintPresence(e.status === 401 ? 'off' : 'warn', e.status === 401 ? '未登录' : '未连接');
    }

    setTimeout(() => {
        const bootEl = $('#boot');
        if (bootEl) bootEl.classList.add('gone');
    }, 420);
}

async function enterApp() {
    $('#auth-screen').classList.add('hidden');
    $('#shell').classList.remove('hidden');
    startHeartbeat();

    chatState.syncMode = store.syncMode;
    const toggle = $('#sync-mode');
    if (toggle) toggle.checked = chatState.syncMode;
    paintSyncMode();

    try { me.profile = await fetchProfile(me.id); } catch { /* 不阻塞 */ }
    paintSelf();

    await loadPeers();
    renderPeers();

    // 预取所有会话对象资料，否则左栏会显示成 "DH #id"
    if (chatState.peers.length) {
        await fetchProfiles(chatState.peers);
        renderPeers();
    }

    const first = chatState.peers[0] || '';
    if (first) await selectPeer(first);
    else renderChatEmpty();
}

function paintSelf() {
    const p = me.profile;
    const nameEl = $('#self-name');
    const idEl = $('#self-id');
    const av = $('#self-avatar');
    if (nameEl) nameEl.textContent = p && p.nickname ? p.nickname : `用户 #${me.id}`;
    if (idEl) idEl.textContent = `UID ${me.id}`;
    if (!av) return;
    const url = avatarUrlOf(p);
    av.innerHTML = url ? `<img src="${esc(url)}" alt="">` : esc(initialOf(p));
}

/* ---------------- 会话列表 ---------------- */

async function loadPeers() {
    const stored = store.peers;

    // 从匹配关系里补充 DH 对象（match 匹配成功即好友）
    let matched = [];
    try {
        const res = await rpc('match', 'listMatches', { pageSize: 50 });
        matched = (res.matches || []).map((m) => String(m.partnerUserId));
    } catch (e) {
        console.warn('listMatches failed', e);
    }

    const merged = [...stored];
    matched.forEach((id) => { if (!merged.includes(id)) merged.push(id); });
    chatState.peers = merged;
    store.peers = merged;
}

function renderPeers() {
    const host = $('#peer-list');
    if (!host) return;

    if (!chatState.peers.length) {
        host.innerHTML = `<div class="inspect-empty" style="padding:36px 14px">
            <span class="empty-glyph">♡</span>
            <strong>还没有对话</strong>
            <p class="tiny">点上方「+ 新对话」填入一个 DH user_id 开始。</p>
        </div>`;
        return;
    }

    host.innerHTML = chatState.peers.map((id) => {
        const list = chatState.messages.get(id) || [];
        const last = list.length ? list[list.length - 1] : null;
        const preview = last ? last.content : '尚未开始对话';
        const prof = profileCache.get(id);
        return `<button class="peer ${id === chatState.activeId ? 'active' : ''}" data-peer="${esc(id)}" type="button">
            ${avatarHtml(prof)}
            <span class="peer-body">
                <strong>${esc(displayName(prof, id))}</strong>
                <small>${esc(preview)}</small>
            </span>
            <span class="peer-del" data-del-peer="${esc(id)}" title="移除">×</span>
        </button>`;
    }).join('');

    $$('[data-peer]', host).forEach((btn) => {
        btn.addEventListener('click', (e) => {
            if (e.target.closest('[data-del-peer]')) return;
            selectPeer(btn.dataset.peer);
        });
    });
    $$('[data-del-peer]', host).forEach((x) => {
        x.addEventListener('click', (e) => {
            e.stopPropagation();
            removePeer(x.dataset.delPeer);
        });
    });
}

async function hydratePeerProfiles() {
    if (!chatState.peers.length) return;
    await fetchProfiles(chatState.peers);
    renderPeers();
    if (chatState.activeId) paintChatHead();
}

function removePeer(id) {
    const pid = String(id);
    chatState.peers = chatState.peers.filter((p) => p !== pid);
    store.peers = chatState.peers;
    chatState.messages.delete(pid);
    chatState.lastId.delete(pid);
    if (chatState.activeId === pid) {
        chatState.activeId = '';
        stopPolling();
    }
    renderPeers();
    if (!chatState.activeId) {
        const next = chatState.peers[0];
        if (next) selectPeer(next); else renderChatEmpty();
    }
}

function promptAddPeer() {
    openModal(`
        <h3>新对话</h3>
        <p class="dim tiny">填入数字人（DH）的 user_id。匹配列表中的对象会自动出现在左栏。</p>
        <label class="field">
            <span>DH user_id</span>
            <input id="add-peer-id" placeholder="例如 1000123">
        </label>
        <div class="modal-foot">
            <button class="btn btn-ghost" data-close type="button">取消</button>
            <button class="btn btn-primary" id="add-peer-ok" type="button">开始对话</button>
        </div>`, {
        onMount(wrap) {
            bindModalClose(wrap);
            const input = $('#add-peer-id', wrap);
            const commit = async () => {
                const id = input.value.trim();
                if (!/^\d+$/.test(id)) {
                    notifyErr('格式不对', 'user_id 必须是数字');
                    return;
                }
                if (!chatState.peers.includes(id)) {
                    chatState.peers.push(id);
                    store.peers = chatState.peers;
                }
                await fetchProfiles([id]);
                closeModal();
                renderPeers();
                selectPeer(id);
            };
            $('#add-peer-ok', wrap).addEventListener('click', commit);
            input.addEventListener('keydown', (e) => { if (e.key === 'Enter') commit(); });
            input.focus();
        },
    });
}

/* ---------------- 聊天面板 ---------------- */

function renderChatEmpty() {
    const head = $('#chat-head');
    const stream = $('#chat-stream');
    if (!head || !stream) return;
    head.innerHTML = `<div class="grow">
            <strong>未选择对话</strong>
            <small>在左侧选择一个 DH，或点「+ 新对话」</small>
        </div>`;
    stream.innerHTML = `<div class="inspect-empty" style="margin:auto">
            <span class="empty-glyph">♡</span>
            <strong>开始一段对话</strong>
            <p>每条回复都由 Agent 运行时生成，可在右侧观察完整执行轨迹。</p>
        </div>`;
    updateComposeState();
}

async function selectPeer(id) {
    const pid = String(id || '');
    if (!pid) { renderChatEmpty(); return; }

    chatState.activeId = pid;
    if (!chatState.messages.has(pid)) chatState.messages.set(pid, []);
    if (!chatState.lastId.has(pid)) chatState.lastId.set(pid, 0);
    if (!chatState.peers.includes(pid)) {
        chatState.peers.push(pid);
        store.peers = chatState.peers;
    }

    renderPeers();
    paintChatHead();
    paintStream();
    updateComposeState();

    await fetchProfiles([pid]);
    paintChatHead();
    renderPeers();

    stopPolling();
    if (!chatState.syncMode) {
        await pollOnce(pid);
        chatState.polling = setInterval(() => pollOnce(pid), 2000);
    }
    updatePollTag();
}

function paintChatHead() {
    const head = $('#chat-head');
    if (!head) return;
    const pid = chatState.activeId;
    if (!pid) { renderChatEmpty(); return; }
    const prof = profileCache.get(pid);
    const conv = `${me.id}:${pid}`;
    head.innerHTML = `
        ${avatarHtml(prof)}
        <div class="grow">
            <strong>${esc(displayName(prof, pid))}</strong>
            <small>DH UID ${esc(pid)} · conversation_id ${esc(conv)}</small>
        </div>
        <span class="poll-tag ${chatState.syncMode ? 'paused' : ''}">
            <i></i><span>${chatState.syncMode ? '轮询已暂停' : '轮询 2s'}</span>
        </span>`;
}

function updatePollTag() {
    const tag = $('#poll-tag');
    if (!tag) return;
    tag.classList.toggle('paused', chatState.syncMode);
    const span = tag.querySelector('span');
    if (span) span.textContent = chatState.syncMode ? '轮询已暂停' : '轮询 2s';
}

function paintStream() {
    const stream = $('#chat-stream');
    if (!stream) return;
    const pid = chatState.activeId;
    if (!pid) { renderChatEmpty(); return; }

    const list = chatState.messages.get(pid) || [];
    if (!list.length) {
        stream.innerHTML = `<div class="inspect-empty" style="margin:auto">
                <span class="empty-glyph">♡</span>
                <strong>还没有消息</strong>
                <p>发一句话，DH 会通过 Agent 运行时回复。</p>
            </div>`;
        return;
    }

    const prof = profileCache.get(pid);
    const ch = prof && prof.nickname ? prof.nickname.trim().slice(0, 1) : '♡';

    stream.innerHTML = list.map((m) => `
        <div class="msg ${m.fromMe ? 'me' : 'them'}">
            ${m.fromMe ? '' : `<span class="msg-avatar">${esc(ch)}</span>`}
            <div class="msg-bubble">${esc(m.content)}${m.pending ? ' …' : ''}</div>
            <span class="msg-meta">${esc(m.at || '')}</span>
        </div>`).join('');

    stream.scrollTop = stream.scrollHeight;
}

function updateComposeState() {
    const has = !!chatState.activeId;
    const input = $('#chat-input');
    const send = $('#chat-send');
    if (input) input.disabled = !has;
    if (send) send.disabled = !has || chatState.sending;
    const hint = $('#compose-hint');
    if (hint) {
        hint.textContent = chatState.syncMode
            ? '同步模式：直接调用 /api/agent/run，一次运行一次返回，并回放 trace。用户消息仅存于本地会话。'
            : '轮询模式：POST /api/ai/chat 后，每 2 秒拉一次 /api/ai/messages（afterId 增量）。用户消息仅存于本地会话。';
    }
}

function stopPolling() {
    if (chatState.polling) clearInterval(chatState.polling);
    chatState.polling = null;
}

/* ---------------- 轮询 ---------------- */

async function pollOnce(peerId) {
    if (!peerId || peerId !== chatState.activeId || chatState.syncMode) return;
    const after = chatState.lastId.get(peerId) || 0;
    try {
        const rows = await rawFetch(
            `/api/ai/messages?dhUserId=${encodeURIComponent(peerId)}&afterId=${after}`
        );
        if (!Array.isArray(rows) || !rows.length) return;

        const list = chatState.messages.get(peerId) || [];
        const known = new Set(list.map((m) => m.key));
        let maxId = after;

        rows.forEach((r) => {
            const id = Number(r.id);
            if (id > maxId) maxId = id;
            const key = `srv-${id}`;
            if (known.has(key)) return;
            list.push({
                key,
                fromMe: String(r.fromUserId) === String(me.id),
                content: r.content,
                at: fmtTime(r.createdAt),
            });
        });

        chatState.lastId.set(peerId, maxId);
        chatState.messages.set(peerId, list);

        if (peerId === chatState.activeId) {
            const stream = $('#chat-stream');
            const atBottom = stream && (stream.scrollHeight - stream.scrollTop - stream.clientHeight < 140);
            paintStream();
            if (atBottom && stream) stream.scrollTop = stream.scrollHeight;
            renderPeers();
        }
    } catch (e) {
        console.warn('poll failed', e.message);
    }
}

/* ---------------- 发送 ---------------- */

async function sendChat() {
    const input = $('#chat-input');
    const pid = chatState.activeId;
    if (!input || !pid || chatState.sending) return;
    const text = input.value.trim();
    if (!text) return;

    chatState.sending = true;
    $('#chat-send').disabled = true;
    input.value = '';
    input.style.height = 'auto';

    const list = chatState.messages.get(pid) || [];
    const localKey = `local-${Date.now()}`;
    list.push({ key: localKey, fromMe: true, content: text, at: fmtTime(Date.now()) });
    chatState.messages.set(pid, list);
    paintStream();
    renderPeers();

    if (chatState.syncMode) {
        await runSyncAgent(pid, text);
    } else {
        await runAsyncChat(pid, text);
    }

    chatState.sending = false;
    $('#chat-send').disabled = false;
    if (chatState.activeId === pid) input.focus();
}

async function runAsyncChat(pid, text) {
    try {
        const data = await rawFetch('/api/ai/chat', {
            method: 'POST',
            body: { dhUserId: Number(pid), message: text },
        });
        showInspectorNotice('已投递', `conversationId = ${data && data.conversationId || `${me.id}:${pid}`}<br>
            轮询中，AI 回复会以气泡形式陆续出现。`);
        // 立即拉一次，减少首字延迟
        await sleep(400);
        await pollOnce(pid);
    } catch (e) {
        markLastFailed(pid);
        notifyErr('发送失败', e.message);
    }
}

async function runSyncAgent(pid, text) {
    const threadId = `${me.id}:${pid}`;
    try {
        const result = await rawFetch('/api/agent/run', {
            method: 'POST',
            body: {
                threadId,
                fromUserId: String(me.id),
                toUserId: String(pid),
                message: text,
            },
        });

        const list = chatState.messages.get(pid) || [];
        const messages = result.messages || [];
        messages.forEach((content, i) => {
            list.push({
                key: `sync-${Date.now()}-${i}`,
                fromMe: false,
                content,
                at: fmtTime(Date.now()),
            });
        });
        chatState.messages.set(pid, list);
        if (chatState.activeId === pid) paintStream();
        renderPeers();

        renderRunResult(result);

        if (result.traceId) {
            try {
                const trace = await rawFetch(`/api/trace/${encodeURIComponent(result.traceId)}`);
                renderTrace(trace);
            } catch (e) {
                notifyInfo('trace 读取失败', e.message);
            }
        }
    } catch (e) {
        markLastFailed(pid);
        notifyErr('Agent 运行失败', e.message);
        renderRunError(e);
    }
}

function markLastFailed(pid) {
    const list = chatState.messages.get(pid) || [];
    if (!list.length) return;
    list[list.length - 1].content += '（发送失败）';
    list[list.length - 1].pending = false;
    paintStream();
}

/* ---------------- 右栏：运行结果 + 轨迹 ---------------- */

const STATUS_META = {
    COMPLETED: { cls: 'st-ok', label: 'COMPLETED' },
    BLOCKED_BY_PRE_HOOK: { cls: 'st-warn', label: 'BLOCKED_BY_PRE_HOOK' },
    DROPPED_BY_POST_HOOK: { cls: 'st-warn', label: 'DROPPED_BY_POST_HOOK' },
    BLOCKED_BY_SAFETY: { cls: 'st-err', label: 'BLOCKED_BY_SAFETY' },
    LLM_FAILED: { cls: 'st-err', label: 'LLM_FAILED' },
    CANCELLED: { cls: 'st-warn', label: 'CANCELLED' },
    ABSORBED: { cls: 'st-warn', label: 'ABSORBED' },
};

const EVENT_TONE = {
    begin: 'violet',
    llm_turn: 'hot',
    auto_commit: 'hot',
    send_message: 'mint',
    history_saved: 'mint',
    history_loaded: '',
    context_loaded: '',
    prompt_rebuilt: '',
    intent: 'violet',
    character_card: 'violet',
    action_prompt: 'violet',
    ai_police: 'warn',
    safety_early_exit: 'warn',
    send_blocked: 'warn',
    blocked: 'warn',
    sticker_rewritten: 'violet',
    follow_up_set: '',
    proactive_context: 'violet',
    context_queried: '',
    history_compression_started: 'warn',
    history_compressed: 'warn',
};

function inspectHosts() {
    return { empty: $('#inspect-empty'), content: $('#inspect-content') };
}

function showInspect() {
    const { empty, content } = inspectHosts();
    if (empty) empty.classList.add('hidden');
    if (content) content.classList.remove('hidden');
}

function clearInspect() {
    const { empty, content } = inspectHosts();
    if (empty) empty.classList.remove('hidden');
    if (content) {
        content.classList.add('hidden');
        content.innerHTML = '';
    }
}

function showInspectorNotice(title, html) {
    showInspect();
    const { content } = inspectHosts();
    if (!content) return;
    content.innerHTML = `
        <div class="trace-status">
            <span class="st-badge st-ok">${esc(title)}</span>
            <div class="grow"><strong>异步投递中</strong><small>${html}</small></div>
        </div>`;
}

function renderRunError(e) {
    showInspect();
    const { content } = inspectHosts();
    if (!content) return;
    content.innerHTML = `
        <div class="trace-status">
            <span class="st-badge st-err">ERROR</span>
            <div class="grow"><strong>运行失败</strong><small>${esc(e.message)}</small></div>
        </div>`;
}

function renderRunResult(r) {
    showInspect();
    const { content } = inspectHosts();
    if (!content) return;

    const meta = STATUS_META[r.status] || { cls: 'st-warn', label: r.status || 'UNKNOWN' };
    const tools = (r.toolCalls || []).join(', ') || '—';

    content.innerHTML = `
        <div class="trace-status">
            <span class="st-badge ${meta.cls}">${esc(meta.label)}</span>
            <div class="grow">
                <strong>${esc(r.model || '未返回模型')}</strong>
                <small>traceId ${esc(r.traceId || '—')}</small>
            </div>
        </div>

        <div class="stat-row">
            <div class="stat"><span>INPUT TOKENS</span><strong>${esc(r.inputTokens ?? 0)}</strong></div>
            <div class="stat"><span>OUTPUT TOKENS</span><strong>${esc(r.outputTokens ?? 0)}</strong></div>
            <div class="stat" style="grid-column:1/-1"><span>TOOL CALLS</span><strong style="font-size:13px">${esc(tools)}</strong></div>
        </div>

        <p class="trace-section-title">投递气泡 · ${(r.messages || []).length}</p>
        <div class="bubble-tags">
            ${(r.messages || []).length
                ? r.messages.map((m) => `<div class="bubble-tag">${esc(m)}</div>`).join('')
                : '<p class="tiny faint">本次运行没有产出用户可见消息（DH 选择沉默或被拦截）。</p>'}
        </div>

        <p class="trace-section-title" style="margin-top:18px">事件时间线</p>
        <div class="timeline" id="trace-timeline">
            <p class="tiny faint">正在读取 trace…</p>
        </div>`;
}

function renderTrace(trace) {
    const host = $('#trace-timeline');
    if (!host) return;

    const events = (trace && trace.events) || [];
    if (!events.length) {
        host.innerHTML = `<p class="tiny faint">
            trace 为空或已过期（完整 trace TTL 30 分钟）。</p>`;
        return;
    }

    const t0 = Number(events[0].at) || 0;
    host.innerHTML = events.map((e) => {
        const name = e.name || 'event';
        const tone = EVENT_TONE[name] ?? '';
        const delta = t0 ? `+${Math.max(0, Number(e.at) - t0)}ms` : '';
        const payload = e.payload && Object.keys(e.payload).length
            ? JSON.stringify(e.payload, null, 2)
            : '';
        return `<div class="ev ${tone}">
            <span class="ev-dot"></span>
            <div class="ev-body">
                <div class="ev-head">
                    <span class="ev-name">${esc(name)}</span>
                    <span class="ev-at">${esc(delta)}</span>
                </div>
                ${payload ? `<pre class="ev-payload">${esc(payload)}</pre>` : ''}
            </div>
        </div>`;
    }).join('');
}

/* ---------------- 调试面板 ---------------- */

const RPC_CATALOG = {
    user: [
        'getProfile', 'batchGetProfile', 'updateProfile', 'upsertOnboarding',
        'replaceUserInterests', 'presignAvatarUpload', 'confirmAvatarUpload',
        'listDhCandidates', 'nearbyUsers', 'pickDhCitiesForCaller',
    ],
    match: [
        'getTodayFeed', 'swipe', 'superHi', 'listMatches', 'getQuota',
        'listFriendUserIds', 'listLikesOfMe', 'recordVisit', 'listVisitsOfMe',
    ],
    post: [
        'createPost', 'getPostDetail', 'listUserPosts', 'deletePost', 'actionLike',
        'createComment', 'listComments', 'deleteComment', 'getRecommendFeed',
    ],
};

const ENDPOINTS = [
    ['POST', '/api/auth/register', '注册并签发 JWT'],
    ['POST', '/api/auth/login', '登录并签发 JWT'],
    ['POST', '/api/presence/heartbeat', '在线心跳（30s）'],
    ['POST', '/api/ai/chat', '异步投递用户消息（202）'],
    ['GET', '/api/ai/messages', '轮询 AI 回复（afterId 增量）'],
    ['POST', '/api/agent/run', '同步运行 Agent，返回 traceId'],
    ['GET', '/api/trace/{traceId}', '读取完整 trace'],
    ['POST', '/api/rpc/{service}/{method}', 'gRPC 的 HTTP 桥'],
];

function openDebugPanel() {
    openModal(`
        <h3>调试面板</h3>

        <p class="trace-section-title">通用 RPC</p>
        <div class="grid-2" style="margin-bottom:10px">
            <label class="field"><span>service</span>
                <select id="dev-service">
                    <option value="user">user</option>
                    <option value="match">match</option>
                    <option value="post">post</option>
                </select></label>
            <label class="field"><span>method</span>
                <input id="dev-method" list="dev-methods" value="listMatches"></label>
        </div>
        <datalist id="dev-methods"></datalist>
        <label class="field"><span>请求体（JSON）</span>
            <textarea id="dev-body" style="min-height:96px;font-family:ui-monospace,monospace;font-size:12px">{}</textarea></label>
        <div class="row" style="display:flex;gap:10px;align-items:center;margin-top:10px">
            <button class="btn btn-primary btn-sm" id="dev-send" type="button">发送</button>
            <span class="tiny faint">int64 传字符串，枚举传名字</span>
        </div>
        <pre class="code-out" id="dev-out" style="margin-top:12px">// 响应</pre>

        <p class="trace-section-title" style="margin-top:18px">已接通的端点</p>
        <div style="display:flex;flex-direction:column;gap:7px">
            ${ENDPOINTS.map(([m, path, desc]) => `
                <div style="display:flex;gap:9px;align-items:center">
                    <span class="chip ${m === 'GET' ? 'st-ok' : 'st-warn'}"
                          style="font-size:10px;padding:2px 8px;border-radius:99px;font-family:ui-monospace,monospace">${m}</span>
                    <span style="flex:1;font-family:ui-monospace,monospace;font-size:11.5px;overflow-wrap:anywhere">${esc(path)}</span>
                    <span class="tiny faint">${esc(desc)}</span>
                </div>`).join('')}
        </div>

        <p class="trace-section-title" style="margin-top:18px">会话</p>
        <label class="field"><span>头像图片基址（可选，拼接 object_key）</span>
            <input id="dev-img-base" value="${esc(store.imgBase)}"
                   placeholder="http://localhost:9100/youjianxin-dating-dev"></label>
        <div style="display:flex;gap:10px;align-items:center;margin-top:10px">
            <button class="btn btn-ghost btn-sm" id="dev-save-img" type="button">保存基址</button>
            <span class="tiny faint">服务端 *_url 实际是 object_key，需前端拼基址</span>
        </div>

        <pre class="code-out" style="margin-top:14px">${esc(JSON.stringify({
            userId: me.id,
            tokenPrefix: store.token.slice(0, 24) + '…',
            origin: location.origin,
            syncMode: chatState.syncMode,
            peers: chatState.peers,
            activeId: chatState.activeId,
        }, null, 2))}</pre>

        <div class="modal-foot">
            <button class="btn btn-ghost" data-close type="button">关闭</button>
        </div>`, {
        onMount(wrap) {
            bindModalClose(wrap);

            const serviceSel = $('#dev-service', wrap);
            const methodInput = $('#dev-method', wrap);
            const datalist = $('#dev-methods', wrap);

            const syncMethods = () => {
                const list = RPC_CATALOG[serviceSel.value];
                datalist.innerHTML = list.map((m) => `<option value="${m}"></option>`).join('');
                methodInput.value = list[0];
            };
            syncMethods();
            serviceSel.addEventListener('change', syncMethods);

            $('#dev-save-img', wrap).addEventListener('click', () => {
                store.imgBase = $('#dev-img-base', wrap).value;
                notifyOk('已保存', store.imgBase || '已清空：头像将退化为首字占位');
                closeModal();
                renderPeers();
                if (chatState.activeId) paintChatHead();
                paintSelf();
            });

            $('#dev-send', wrap).addEventListener('click', async () => {
                const out = $('#dev-out', wrap);
                let body;
                try {
                    body = JSON.parse($('#dev-body', wrap).value || '{}');
                } catch (e) {
                    out.className = 'code-out err';
                    out.textContent = '请求体不是合法 JSON：' + e.message;
                    return;
                }
                out.className = 'code-out';
                out.textContent = '// 请求中…';
                try {
                    const data = await rpc(serviceSel.value, methodInput.value.trim(), body);
                    out.textContent = JSON.stringify(data, null, 2);
                    // 顺手把资料缓存刷新一下，避免界面显示旧昵称
                    profileCache.clear();
                } catch (e) {
                    out.className = 'code-out err';
                    out.textContent = `// ${e.message}${e.code ? ` (code=${e.code})` : ''}`;
                }
            });
        },
    });
}

/* ---------------- 壳交互 ---------------- */

function bindShell() {
    $('#add-peer').addEventListener('click', promptAddPeer);

    $('#refresh-peers').addEventListener('click', async () => {
        profileCache.clear();
        await loadPeers();
        await hydratePeerProfiles();
        notifyOk('已刷新', `共 ${chatState.peers.length} 个会话`);
    });

    $('#self-card').addEventListener('click', async () => {
        const p = me.profile || await fetchProfile(me.id).catch(() => null);
        me.profile = p;
        paintSelf();
        openModal(`
            <h3>${esc(p && p.nickname || `用户 #${me.id}`)}</h3>
            <pre class="code-out">${esc(JSON.stringify({
                userId: p && p.userId,
                nickname: p && p.nickname,
                userType: p && p.userType,
                gender: p && p.gender,
                age: p && p.age,
                pending: p && p.pending,
                regulationStatus: p && p.regulationStatus,
                lastOpenAtMs: p && p.lastOpenAtMs,
            }, null, 2))}</pre>
            <div class="modal-foot">
                <button class="btn btn-ghost" data-close type="button">关闭</button>
            </div>`, { onMount: bindModalClose });
    });

    $('#logout-btn').addEventListener('click', () => {
        if (confirm('确定退出登录？')) handleLogout(false);
    });

    const syncToggle = $('#sync-mode');
    syncToggle.addEventListener('change', () => {
        chatState.syncMode = syncToggle.checked;
        store.syncMode = chatState.syncMode;
        updateComposeState();
        paintChatHead();
        updatePollTag();
        stopPolling();
        if (!chatState.syncMode && chatState.activeId) {
            pollOnce(chatState.activeId);
            chatState.polling = setInterval(() => pollOnce(chatState.activeId), 2000);
        }
    });

    const input = $('#chat-input');
    input.addEventListener('input', () => {
        input.style.height = 'auto';
        input.style.height = Math.min(140, input.scrollHeight) + 'px';
    });
    input.addEventListener('keydown', (e) => {
        if (e.key === 'Enter' && !e.shiftKey) {
            e.preventDefault();
            sendChat();
        }
    });
    $('#chat-send').addEventListener('click', sendChat);

    $('#open-debug').addEventListener('click', openDebugPanel);
    $('#clear-inspect').addEventListener('click', () => {
        clearInspect();
        notifyInfo('已清空', '轨迹面板已重置');
    });

    $('#toggle-inspect').addEventListener('click', () => {
        const shell = $('#shell');
        if (window.matchMedia('(max-width: 1040px)').matches) {
            shell.classList.toggle('inspect-open');
        } else {
            shell.classList.toggle('inspect-collapsed');
        }
    });

    // 窄屏下点聊天区收起抽屉
    $('#chat-stream').addEventListener('click', () => {
        $('#shell').classList.remove('inspect-open');
    });

    window.addEventListener('keydown', (e) => {
        if (e.key === 'Escape') closeModal();
    });
}

function paintSyncMode() {
    updateComposeState();
    updatePollTag();
}

document.addEventListener('DOMContentLoaded', boot);
