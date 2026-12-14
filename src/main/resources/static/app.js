// 詳細設計 8. 前端面: fetch + HTML5 Drag&Drop のみ（ビルド工程なしの ES module）。
// 画面全体再構築（render）+ scrollLeft / フォーカス復元。絞り込み中は列を保持し該当カードのみ表示する。

const state = {
  board: null,
  q: '',
  label: '',
  priority: '',
  savedAt: null,
  drag: null,
};

const el = (id) => document.getElementById(id);
const boardEl = el('board');
// ---------------------------------------------------------------- API 層

/** ProblemDetail + code（詳細設計 5.3）を運ぶ例外。 */
class ApiError extends Error {
  constructor(status, problem) {
    super((problem && (problem.detail || problem.title)) || `HTTP ${status}`);
    this.status = status;
    this.problem = problem || {};
    this.code = this.problem.code || null;
  }

  /** 400 の fieldErrors を 1 行にまとめる。 */
  fieldMessage() {
    const errors = this.problem.properties && this.problem.properties.fieldErrors;
    if (Array.isArray(errors) && errors.length > 0) {
      return errors.map((entry) => `${entry.field}: ${entry.message}`).join(' / ');
    }
    return this.message;
  }
}

async function request(method, url, body) {
  const options = { method, headers: { Accept: 'application/json' } };
  if (body !== undefined) {
    options.headers['Content-Type'] = 'application/json;charset=UTF-8';
    options.body = JSON.stringify(body);
  }
  const response = await fetch(url, options);
  const text = await response.text();
  let payload = null;
  if (text) {
    try {
      payload = JSON.parse(text);
    } catch (parseFailure) {
      payload = { detail: text.slice(0, 200) };
    }
  }
  if (!response.ok) {
    throw new ApiError(response.status, payload);
  }
  return payload;
}

/** F9: 直近の版数を添えて送信する。 */
function versionSuffix() {
  return state.board ? `?expectedVersion=${state.board.version}` : '';
}

const api = {
  board: (query) => request('GET', `/api/board${query}`),
  labels: () => request('GET', '/api/labels'),
  createCard: (payload) => request('POST', '/api/cards', payload),
  updateCard: (id, payload) => request('PATCH', `/api/cards/${id}`, payload),
  deleteCard: (id) => request('DELETE', `/api/cards/${id}${versionSuffix()}`, undefined),
  moveCard: (id, payload) => request('POST', `/api/cards/${id}/move`, payload),
  createColumn: (payload) => request('POST', '/api/columns', payload),
  updateColumn: (id, payload) => request('PATCH', `/api/columns/${id}`, payload),
  moveColumn: (id, index) => request('POST', `/api/columns/${id}/move`, { index }),
  deleteColumn: (id, reassignTo) => {
    const params = new URLSearchParams();
    if (reassignTo) params.set('reassignTo', reassignTo);
    if (state.board) params.set('expectedVersion', String(state.board.version));
    const query = params.toString();
    return request('DELETE', `/api/columns/${id}${query ? `?${query}` : ''}`, undefined);
  },
};

function boardQuery() {
  const params = new URLSearchParams();
  if (state.q) params.set('q', state.q);
  if (state.label) params.set('label', state.label);
  if (state.priority) params.set('priority', state.priority);
  const query = params.toString();
  return query ? `?${query}` : '';
}

// ------------------------------------------------------------------ 状態

async function load({ quiet = false } = {}) {
  try {
    state.board = await api.board(boardQuery());
    state.savedAt = new Date();
    render();
    await refreshLabelOptions();
    reportSaved();
  } catch (error) {
    setStatus(`読み込みに失敗: ${error.message}`, true);
    if (!quiet) console.error(error);
  }
}

async function refreshLabelOptions() {
  const select = el('label-filter');
  const usage = await api.labels();
  const previous = state.label || select.value;
  select.replaceChildren(new Option('label▾', ''));
  for (const item of usage) {
    select.append(new Option(`${item.label} (${item.count})`, item.label));
  }
  select.value = usage.some((item) => item.label === previous) ? previous : '';
  state.label = select.value;
}

function reportSaved() {
  const stamp = state.savedAt ? state.savedAt.toTimeString().slice(0, 8) : '--:--:--';
  setStatus(`保存済み ${stamp} · 総カード ${totalCards()}`, false);
}

function totalCards() {
  if (!state.board) return 0;
  return state.board.columns.reduce((sum, column) => sum + column.cards.length, 0);
}

function setStatus(text, isError) {
  el('save-state').textContent = text;
  document.querySelector('.statusbar').classList.toggle('error', Boolean(isError));
}

function isFiltering() {
  return Boolean(state.q || state.label || state.priority);
}

// ------------------------------------------------------------- 再描画

/** 全面再構築 + scrollLeft / フォーカス復元（詳細設計 8.）。 */
function render() {
  const board = state.board;
  if (!board) return;

  el('board-name').textContent = board.name;
  el('version').textContent = `v${board.version}`;

  const scrollLeft = boardEl.scrollLeft;
  const active = document.activeElement;
  const focusKey = active && active.dataset ? active.dataset.focusKey : null;
  const caret = active && typeof active.selectionStart === 'number' ? active.selectionStart : null;

  boardEl.replaceChildren(...board.columns.map((column, index) => columnNode(column, index)));

  boardEl.scrollLeft = scrollLeft;
  if (focusKey) {
    const restored = boardEl.querySelector(`[data-focus-key="${focusKey}"]`);
    if (restored) {
      restored.focus();
      if (caret !== null && typeof restored.setSelectionRange === 'function') {
        try {
          restored.setSelectionRange(caret, caret);
        } catch (ignored) {
          /* number/select 等では設定不可 */
        }
      }
    }
  }
}

function columnNode(column, index) {
  const total = state.board.columns.length;
  const section = document.createElement('section');
  section.className = 'column';
  section.dataset.columnId = column.id;

  const header = document.createElement('header');
  const title = document.createElement('span');
  title.className = 'title';
  title.textContent = column.title;
  title.title = 'ダブルクリックで名称変更';
  title.addEventListener('dblclick', () => renameColumn(column));

  const wip = document.createElement('span');
  const overLimit = column.wipLimit > 0 && column.cards.length > column.wipLimit;
  wip.className = `wip${overLimit ? ' over' : ''}`;
  wip.textContent = column.wipLimit > 0
    ? `(${column.cards.length}/${column.wipLimit})`
    : `(${column.cards.length})`;
  wip.title = 'クリックで WIP 上限を変更';
  wip.addEventListener('click', () => changeWipLimit(column));

  header.append(title, wip);
  header.append(iconButton('◀', '左へ移動', () => moveColumn(column, index - 1), index === 0));
  header.append(iconButton('▶', '右へ移動', () => moveColumn(column, index + 1), index === total - 1));
  header.append(iconButton('✎', '名称変更', () => renameColumn(column)));
  header.append(iconButton('✕', '列を削除', () => deleteColumn(column)));

  const cards = document.createElement('div');
  cards.className = 'cards';
  cards.dataset.columnId = column.id;
  for (const card of column.cards) {
    cards.append(cardNode(card, column));
  }
  attachDropTarget(cards, column, section);

  const footer = document.createElement('footer');
  const addCard = document.createElement('button');
  addCard.type = 'button';
  addCard.textContent = isFiltering() ? 'カード追加（絞り込み中）' : 'カード追加';
  addCard.addEventListener('click', () => openCardDialog(null, column));
  footer.append(addCard);

  section.append(header, cards, footer);
  return section;
}

function iconButton(text, label, onClick, disabled = false) {
  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'icon';
  button.textContent = text;
  button.title = label;
  button.setAttribute('aria-label', label);
  button.disabled = disabled;
  button.dataset.focusKey = `icon:${label}:${text}`;
  button.addEventListener('click', onClick);
  return button;
}

function cardNode(card, column) {
  const article = document.createElement('article');
  article.className = `card ${(card.priority || 'NONE').toLowerCase()}`;
  article.draggable = true;
  article.tabIndex = 0;
  article.dataset.cardId = card.id;
  article.dataset.columnId = column.id;
  article.dataset.focusKey = `card:${card.id}`;
  if (card.description) {
    article.title = card.description;
  }

  const title = document.createElement('div');
  title.className = 'title';
  title.textContent = card.title;

  const meta = document.createElement('div');
  meta.className = 'meta';
  if (card.priority && card.priority !== 'NONE') {
    meta.append(chip(card.priority));
  }
  for (const label of card.labels || []) {
    meta.append(chip(`#${label}`));
  }
  if (card.assignee) {
    meta.append(chip(`@${card.assignee}`));
  }
  if (card.dueDate) {
    const due = chip(card.dueDate);
    due.classList.add('due');
    if (isOverdue(card, column)) {
      due.classList.add('overdue');
    }
    meta.append(due);
  }

  article.append(title, meta);
  article.addEventListener('click', () => openCardDialog(card, column));
  article.addEventListener('keydown', (event) => {
    if (event.key === 'Enter') {
      openCardDialog(card, column);
    }
  });
  article.addEventListener('dragstart', (event) => {
    state.drag = { cardId: card.id, fromColumnId: column.id };
    article.classList.add('dragging');
    event.dataTransfer.effectAllowed = 'move';
    event.dataTransfer.setData('text/plain', card.id);
  });
  article.addEventListener('dragend', () => {
    state.drag = null;
    article.classList.remove('dragging');
    clearDropIndicator();
  });
  return article;
}

function chip(text) {
  const span = document.createElement('span');
  span.className = 'label';
  span.textContent = text;
  return span;
}

/** 完了列以外で締切过去なら強調。 */
function isOverdue(card, column) {
  if (!card.dueDate) return false;
  const today = new Date();
  const stamp = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-${String(today.getDate()).padStart(2, '0')}`;
  return card.dueDate < stamp && !/完了|done/i.test(column.title);
}

// ------------------------------------------------------ ドラッグ＆ドロップ

let dropIndicator = null;

function attachDropTarget(cards, column, section) {
  cards.addEventListener('dragover', (event) => {
    if (!state.drag) return;
    event.preventDefault();
    event.dataTransfer.dropEffect = 'move';
    document.querySelectorAll('.column.drop-target').forEach((node) => node.classList.remove('drop-target'));
    section.classList.add('drop-target');
    showDropLine(cards, event.clientY);
  });

  cards.addEventListener('dragleave', (event) => {
    if (!section.contains(event.relatedTarget)) {
      section.classList.remove('drop-target');
      if (dropIndicator && dropIndicator.parentNode === cards) {
        dropIndicator.remove();
      }
    }
  });

  cards.addEventListener('drop', (event) => {
    if (!state.drag) return;
    event.preventDefault();
    const index = dropIndex(column, cards, event.clientY);
    const cardId = state.drag.cardId;
    const fromColumnId = state.drag.fromColumnId;
    clearDropIndicator();
    moveCard(cardId, column.id, index, fromColumnId === column.id, false);
  });
}

function showDropLine(cards, clientY) {
  if (!dropIndicator) {
    dropIndicator = document.createElement('div');
    dropIndicator.className = 'drop-line';
  }
  const reference = visibleCards(cards)[dropVisualPosition(cards, clientY)] || null;
  cards.insertBefore(dropIndicator, reference);
}

function clearDropIndicator() {
  if (dropIndicator && dropIndicator.parentNode) {
    dropIndicator.remove();
  }
  document.querySelectorAll('.column.drop-target').forEach((node) => node.classList.remove('drop-target'));
}

function visibleCards(cards) {
  return [...cards.querySelectorAll('.card:not(.dragging)')];
}

function dropVisualPosition(cards, clientY) {
  const nodes = visibleCards(cards);
  for (let position = 0; position < nodes.length; position += 1) {
    const rect = nodes[position].getBoundingClientRect();
    if (clientY < rect.top + rect.height / 2) {
      return position;
    }
  }
  return nodes.length;
}

/**
 * 列内の実添字へ変換する。絞り込みで非表示のカードがある場合も実際の位置を使う（4.2）。
 * 同一列内では「除去してから挿入」のため、後ろへ下げる場合は 1 補正する。
 */
function dropIndex(column, cards, clientY) {
  const nodes = visibleCards(cards);
  const position = dropVisualPosition(cards, clientY);
  let index = column.cards.length;
  if (position < nodes.length) {
    const anchorId = nodes[position].dataset.cardId;
    const realIndex = column.cards.findIndex((card) => card.id === anchorId);
    if (realIndex >= 0) {
      index = realIndex;
    }
  }
  const fromIndex = column.cards.findIndex((card) => card.id === state.drag.cardId);
  if (fromIndex >= 0 && index > fromIndex) {
    index -= 1;
  }
  return Math.max(0, index);
}

// ------------------------------------------------------------- 変更操作

/**
 * 変更を送り、成功後は再読込する（write-through 済みの正を反映、F8/F9）。
 *
 * @param options.onWipConflict 409 WIP_LIMIT_EXCEEDED 時の再送処理（force 移動など）
 */
async function send(action, options = {}) {
  try {
    await action();
    await load({ quiet: true });
    return true;
  } catch (error) {
    return handleFailure(error, options);
  }
}

/** 409 の扱い（競合は再読込、WIP 超過は force 確認、列非空は移管選択、8.） */
async function handleFailure(error, options = {}) {
  if (error.status === 409 && error.code === 'VERSION_CONFLICT') {
    await ask({
      title: '更新が競合しました',
      message: `${error.message}\n他のタブ / 端末が先に保存したため、最新を読み込み直しました。`,
      valueLabel: null,
    });
    await load({ quiet: true });
    return false;
  }
  if (error.status === 409 && error.code === 'WIP_LIMIT_EXCEEDED' && options.onWipConflict) {
    const answer = await ask({
      title: 'WIP 上限を超過',
      message: `${error.message}\n上限を超えて移動しますか？`,
      valueLabel: null,
      forceLabel: 'force で移動',
    });
    if (answer.action === 'force') {
      return send(options.onWipConflict, { ...options, onWipConflict: null });
    }
    await load({ quiet: true });
    return false;
  }
  if (error.status === 400 && options.showFieldErrors) {
    options.showFieldErrors(error.fieldMessage());
    return false;
  }
  setStatus(`${error.status}${error.code ? ` ${error.code}` : ''}: ${error.message}`, true);
  await load({ quiet: true });
  return false;
}

async function moveCard(cardId, columnId, index, sameColumn, force) {
  const payload = { columnId, index, force, expectedVersion: state.board ? state.board.version : null };
  return send(() => api.moveCard(cardId, payload), {
    onWipConflict: () => api.moveCard(cardId, { ...payload, force: true }),
  });
}

// ------------------------------------------------------------------ 対話

let editing = null;

/**
 * 汎用ダイアログ。戻り値は `{ action: 'ok' | 'force' | 'cancel', value, choice }`。
 *
 * @param options.valueLabel 入力欄のラベル（null で非表示）
 * @param options.choices    選択肢（移管先セレクト）
 * @param options.forceLabel 「force で移動」ボタンラベル（WIP 超過確認用）
 */
function ask(options = {}) {
  return new Promise((resolve) => {
    const dialog = el('prompt-dialog');
    const form = el('prompt-form');
    const forceButton = el('prompt-force');
    const choice = el('prompt-choice');
    const choiceLabel = el('prompt-choice-label');
    const valueWrapper = el('prompt-value-label');
    const valueInput = el('prompt-value');

    el('prompt-title').textContent = options.title || '確認';
    el('prompt-message').textContent = options.message || '';
    el('prompt-error').textContent = '';

    const choices = options.choices || null;
    if (choices && choices.length > 0) {
      choiceLabel.hidden = false;
      choice.hidden = false;
      choice.replaceChildren(new Option('（移管しない）', ''));
      for (const item of choices) {
        choice.append(new Option(item.label, item.value));
      }
      valueWrapper.hidden = true;
    } else if (options.valueLabel === null) {
      choiceLabel.hidden = true;
      choice.hidden = true;
      valueWrapper.hidden = true;
    } else {
      choiceLabel.hidden = true;
      choice.hidden = true;
      valueWrapper.hidden = false;
      el('prompt-value-text').textContent = options.valueLabel || '値';
      valueInput.value = options.value || '';
    }

    let outcome = { action: 'cancel', value: '', choice: '' };
    const collect = (action) => {
      outcome = { action, value: valueInput.value, choice: choice.value };
    };
    const onSubmit = (event) => {
      event.preventDefault();
      collect('ok');
      dialog.close();
    };
    const onCancel = () => {
      collect('cancel');
      dialog.close();
    };
    const onForce = () => {
      collect('force');
      dialog.close();
    };
    const onClose = () => {
      form.removeEventListener('submit', onSubmit);
      el('prompt-cancel').removeEventListener('click', onCancel);
      forceButton.removeEventListener('click', onForce);
      dialog.removeEventListener('close', onClose);
      resolve(outcome);
    };

    form.addEventListener('submit', onSubmit);
    el('prompt-cancel').addEventListener('click', onCancel);
    forceButton.addEventListener('click', onForce);
    dialog.addEventListener('close', onClose);

    forceButton.hidden = !options.forceLabel;
    if (options.forceLabel) {
      forceButton.textContent = options.forceLabel;
    }
    dialog.showModal();
    if (!valueWrapper.hidden) {
      valueInput.focus();
      valueInput.select();
    }
  });
}

function openCardDialog(card, column) {
  editing = { card: card || null, columnId: column.id };
  el('card-dialog-title').textContent = card ? 'カード編集' : `新規カード — ${column.title}`;
  el('f-title').value = card ? card.title : '';
  el('f-description').value = card && card.description ? card.description : '';
  el('f-priority').value = card ? card.priority || 'NONE' : 'NONE';
  el('f-assignee').value = card && card.assignee ? card.assignee : '';
  el('f-due').value = card && card.dueDate ? card.dueDate : '';
  el('f-labels').value = card && card.labels ? card.labels.join(', ') : '';
  el('card-error').textContent = '';
  el('card-delete').hidden = !card;
  el('card-dialog').showModal();
  el('f-title').focus();
}

function splitList(raw) {
  return (raw || '')
    .split(',')
    .map((item) => item.trim())
    .filter((item) => item.length > 0);
}

function cardPayload() {
  return {
    title: el('f-title').value.trim(),
    description: el('f-description').value,
    priority: el('f-priority').value,
    labels: splitList(el('f-labels').value),
    assignee: el('f-assignee').value.trim(),
    dueDate: el('f-due').value || null,
    expectedVersion: state.board ? state.board.version : null,
  };
}

async function submitCard() {
  if (!editing) return;
  const payload = cardPayload();
  const isEdit = Boolean(editing.card);
  const cardId = isEdit ? editing.card.id : null;
  const columnId = editing.columnId;
  const action = isEdit
    ? () => api.updateCard(cardId, payload)
    : () => api.createCard({ ...payload, columnId });
  const ok = await send(action, {
    showFieldErrors: (message) => {
      el('card-error').textContent = message;
    },
  });
  if (ok) {
    el('card-dialog').close();
  }
}

async function deleteEditingCard() {
  if (!editing || !editing.card) return;
  const title = editing.card.title;
  const cardId = editing.card.id;
  const answer = await ask({
    title: 'カードを削除',
    message: `「${title}」を削除しますか？`,
    valueLabel: null,
  });
  if (answer.action !== 'ok') return;
  const ok = await send(() => api.deleteCard(cardId));
  if (ok) {
    el('card-dialog').close();
  }
}

// ------------------------------------------------------------- 列の操作

async function addColumn() {
  const name = await ask({ title: '列を追加', message: '新しい列名を入力してください。', valueLabel: '列名' });
  if (name.action !== 'ok' || !name.value.trim()) return;
  const wip = await ask({
    title: 'WIP 上限',
    message: `「${name.value.trim()}」の WIP 上限（0 = 無制限）`,
    valueLabel: 'WIP 上限',
    value: '0',
  });
  if (wip.action !== 'ok') return;
  await send(() => api.createColumn({
    title: name.value.trim(),
    wipLimit: Number(wip.value) || 0,
    expectedVersion: state.board ? state.board.version : null,
  }));
}

async function renameColumn(column) {
  const answer = await ask({
    title: '列名を変更',
    message: `「${column.title}」の新しい列名`,
    valueLabel: '列名',
    value: column.title,
  });
  if (answer.action !== 'ok' || !answer.value.trim()) return;
  await send(() => api.updateColumn(column.id, {
    title: answer.value.trim(),
    expectedVersion: state.board ? state.board.version : null,
  }));
}

async function changeWipLimit(column) {
  const answer = await ask({
    title: 'WIP 上限',
    message: `「${column.title}」の WIP 上限（0 = 無制限）`,
    valueLabel: 'WIP 上限',
    value: String(column.wipLimit),
  });
  if (answer.action !== 'ok') return;
  await send(() => api.updateColumn(column.id, {
    wipLimit: Number(answer.value) || 0,
    expectedVersion: state.board ? state.board.version : null,
  }));
}

async function moveColumn(column, index) {
  await send(() => api.moveColumn(column.id, index));
}

async function deleteColumn(column) {
  const others = state.board.columns.filter((candidate) => candidate.id !== column.id);
  if (others.length === 0) {
    setStatus('最終列は削除できません（LAST_COLUMN）', true);
    return;
  }
  const choices = column.cards.length > 0
    ? others.map((candidate) => ({ label: `${candidate.title}（${candidate.cards.length}）`, value: candidate.id }))
    : null;
  const answer = await ask({
    title: '列を削除',
    message: column.cards.length > 0
      ? `「${column.title}」に ${column.cards.length} 枚残っています。移管先を選んでください。`
      : `「${column.title}」を削除しますか？`,
    valueLabel: null,
    choices,
  });
  if (answer.action !== 'ok') return;
  await send(() => api.deleteColumn(column.id, answer.choice || null));
}

// ---------------------------------------------------------------- 初期化

function wire() {
  el('add-card').addEventListener('click', () => {
    const columns = state.board ? state.board.columns : [];
    if (columns.length === 0) {
      setStatus('列がありません。先に列を追加してください', true);
      return;
    }
    openCardDialog(null, columns[0]);
  });
  el('add-column').addEventListener('click', addColumn);
  el('reload').addEventListener('click', () => load());

  let debounce = null;
  el('search').addEventListener('input', (event) => {
    state.q = event.target.value.trim();
    clearTimeout(debounce);
    debounce = setTimeout(() => load({ quiet: true }), 300);
  });
  el('label-filter').addEventListener('change', (event) => {
    state.label = event.target.value;
    load();
  });
  el('priority-filter').addEventListener('change', (event) => {
    state.priority = event.target.value;
    load();
  });

  el('card-form').addEventListener('submit', (event) => {
    event.preventDefault();
    submitCard();
  });
  el('card-cancel').addEventListener('click', () => el('card-dialog').close());
  el('card-delete').addEventListener('click', deleteEditingCard);
  el('prompt-cancel').addEventListener('click', () => el('prompt-dialog').close());

  // 他タブで更新された可能性が高いタイミングで取り込む（F9 の競合を減らす）
  window.addEventListener('focus', () => {
    if (!document.querySelector('dialog[open]')) {
      load({ quiet: true });
    }
  });
}

wire();
load();
