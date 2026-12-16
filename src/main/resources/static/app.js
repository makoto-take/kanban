// 詳細設計 8. 前端面: fetch + HTML5 Drag&Drop のみ（ビルド工程なしの ES module）。
// 画面全体再構築（render）+ scrollLeft / フォーカス復元。絞り込み中は列を保持し該当カードのみ表示する。

const state = {
  board: null,
  q: '',
  label: '',
  priority: '',
  savedAt: null,
  drag: null,
  laneDrag: null,
  redmine: { status: null, issues: [], loading: false },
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
  moveColumn: (id, index) => request('POST', `/api/columns/${id}/move`, {
    index,
    expectedVersion: state.board ? state.board.version : null,
  }),
  deleteColumn: (id, reassignTo) => {
    const params = new URLSearchParams();
    if (reassignTo) params.set('reassignTo', reassignTo);
    if (state.board) params.set('expectedVersion', String(state.board.version));
    const query = params.toString();
    return request('DELETE', `/api/columns/${id}${query ? `?${query}` : ''}`, undefined);
  },
  // Redmine 連携（片方向インポート）。API キーはサーバー側で保持し、ブラウザは触れない。
  redmineStatus: (probe = false) => request('GET', `/api/redmine/status?probe=${probe}`),
  redmineIssues: (query) => request('GET', `/api/redmine/issues?${query}`),
  redmineImport: (payload) => request('POST', '/api/redmine/import', payload),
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
  header.draggable = true;
  header.title = 'ドラッグしてレーンを並べ替え';

  const handle = document.createElement('span');
  handle.className = 'handle';
  handle.textContent = '⠿';
  handle.setAttribute('aria-hidden', 'true');
  header.append(handle);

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

  header.addEventListener('dragstart', (event) => startLaneDrag(event, section, column, index));
  header.addEventListener('dragend', () => endLaneDrag(section));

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
  if (card.source) {
    meta.append(sourceChip(card.source));
  }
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
    state.laneDrag = null;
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

// ------------------------------------------------------ レーン（列）の D&D
//
// 列ヘッダを掴んで横並べ替えする。カード D&D とは state を分離しており、
// 双方の dragover / drop は自身の drag が立つまで無応答（相互干渉しない）。
// 挿入位置は「被ドラッグ列を除いた残り列」で決めるため、算出した添字が
// サーバー Board.moveColumn の index（除去後リストの添字、4.2）と直接一致する。

let laneDropLine = null;
/**
 * dragstart 時点で「被ドラッグ列を除く残り列」の矩形を固定する。
 * 差し込み線（4px + gap）が実測矩形を押し戻すと hit テストが震動するため、
 * スクロール差分だけ補正してキャプチャ済みの矩形を使う。
 */
let laneSnapshot = [];
let laneScrollAtCapture = 0;

/** boardEl は render で中身だけ差し替わるため、ハンドラは 1 回だけ張る。 */
function attachLaneDragTargets() {
  boardEl.addEventListener('dragover', (event) => {
    if (!state.laneDrag) return;
    event.preventDefault();
    event.dataTransfer.dropEffect = 'move';
    autoScrollBoard(event.clientX);
    showLaneDropLine(laneVisualPosition(event.clientX));
  });

  boardEl.addEventListener('drop', (event) => {
    if (!state.laneDrag) return;
    event.preventDefault();
    const { columnId, fromIndex } = state.laneDrag;
    const index = laneVisualPosition(event.clientX);
    // 元の位置に戻した場合はサーバーに触らない（版数を無駄に増やさない）
    if (index !== fromIndex) {
      reorderColumn(columnId, index);
    }
  });
}

function startLaneDrag(event, section, column, index) {
  const target = event.target;
  if (target && typeof target.closest === 'function'
      && target.closest('button, input, select, textarea, a')) {
    event.preventDefault();
    return;
  }
  state.laneDrag = { columnId: column.id, fromIndex: index };
  state.drag = null;
  section.classList.add('lane-dragging');
  captureLaneSnapshot();
  event.dataTransfer.effectAllowed = 'move';
  event.dataTransfer.setData('text/plain', `column:${column.id}`);
  // 掴んだヘッダではなくレーン全体を追従させる（どの列を動かしているか分かりやすい）
  if (typeof event.dataTransfer.setDragImage === 'function') {
    const box = section.getBoundingClientRect();
    event.dataTransfer.setDragImage(
        section,
        Math.min(Math.max(event.clientX - box.left, 0), box.width),
        Math.min(Math.max(event.clientY - box.top, 0), box.height));
  }
}

/** drop の有無に関わらず発火するので、後片付けは dragend で行う。 */
function endLaneDrag(section) {
  state.laneDrag = null;
  laneSnapshot = [];
  section.classList.remove('lane-dragging');
  clearLaneIndicator();
}

function captureLaneSnapshot() {
  laneScrollAtCapture = boardEl.scrollLeft;
  laneSnapshot = remainingColumns().map((node) => {
    const rect = node.getBoundingClientRect();
    return { columnId: node.dataset.columnId, left: rect.left, width: rect.width };
  });
}

/** 残り列（= 除去後リスト）のうち、この X 座標はどれより前か（サーバーの index と同義、4.2）。 */
function laneVisualPosition(clientX) {
  const shift = boardEl.scrollLeft - laneScrollAtCapture;
  for (let position = 0; position < laneSnapshot.length; position += 1) {
    const entry = laneSnapshot[position];
    if (clientX < entry.left - shift + entry.width / 2) {
      return position;
    }
  }
  return laneSnapshot.length;
}

function remainingColumns() {
  return [...boardEl.querySelectorAll('.column:not(.lane-dragging)')];
}

function showLaneDropLine(position) {
  if (!laneDropLine) {
    laneDropLine = document.createElement('div');
    laneDropLine.className = 'lane-drop-line';
  }
  const anchor = laneAnchorFor(position);
  if (laneDropLine.parentNode === boardEl && laneDropLine.nextSibling === anchor) {
    return;
  }
  boardEl.insertBefore(laneDropLine, anchor);
}

/**
 * 差し込み線の挿入アンカー（= 残り列の position 番目、末尾ならその次に来るノード）。
 *
 * <p>末尾位置で null にすると「被ドラッグ列の後ろ」まで進んでしまうため、
 * 残り列の最後の次（＝ドラッグ中の列そのもの）をアンカーにして正しい隙間へ挿す。
 */
function laneAnchorFor(position) {
  if (position < laneSnapshot.length) {
    return boardEl.querySelector(`.column[data-column-id="${laneSnapshot[position].columnId}"]`);
  }
  if (laneSnapshot.length === 0) {
    return null;
  }
  const last = boardEl.querySelector(`.column[data-column-id="${laneSnapshot[laneSnapshot.length - 1].columnId}"]`);
  return last ? last.nextSibling : null;
}

function clearLaneIndicator() {
  if (laneDropLine && laneDropLine.parentNode) {
    laneDropLine.remove();
  }
}

/** ボード端までドラッグしたら横スクロール（列が多い場合の救済、詳細設計 8.）。 */
function autoScrollBoard(clientX) {
  const rect = boardEl.getBoundingClientRect();
  const edge = 56;
  if (clientX < rect.left + edge) {
    boardEl.scrollLeft -= 18;
  } else if (clientX > rect.right - edge) {
    boardEl.scrollLeft += 18;
  }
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

/** D&D からの並び替え。失敗時は handleFailure が status 表示 + 再読込する。 */
function reorderColumn(columnId, index) {
  return send(() => api.moveColumn(columnId, index));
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

// ------------------------------------------------------------- Redmine 連携

/** 外部参照バッジ（Redmine 課題へ飛ぶリンク。card.source は CardSourceDto）。 */
function sourceChip(source) {
  const text = `#${source.id}`;
  if (!source.url) {
    return chip(text);
  }
  const anchor = document.createElement('a');
  anchor.className = 'label source';
  anchor.href = source.url;
  anchor.target = '_blank';
  anchor.rel = 'noopener noreferrer';
  anchor.textContent = text;
  anchor.title = `${source.type} #${source.id}`;
  anchor.addEventListener('click', (event) => event.stopPropagation());
  return anchor;
}

function redmineQuery() {
  const params = new URLSearchParams();
  const q = el('r-q').value.trim();
  if (q) params.set('q', q);
  params.set('status', el('r-status').value);
  if (el('r-mine').checked) params.set('mine', 'true');
  const limit = Number(el('r-limit').value) || 0;
  if (limit > 0) params.set('limit', String(limit));
  return params;
}

/** ダイアログを開き、連携状態と課題一覧を描く。未設定なら 503 を案内する。 */
async function openRedmineDialog() {
  el('redmine-error').textContent = '';
  fillRedmineColumns();
  el('redmine-dialog').showModal();
  await refreshRedmine();
}

/** 取り込み先列の選択肢をボードから作る（Redmine 側の列映射が外れた時の手動escape）。 */
function fillRedmineColumns() {
  const select = el('r-column');
  const previous = select.value;
  select.replaceChildren(new Option('（設定の映射を使う）', ''));
  for (const column of state.board ? state.board.columns : []) {
    select.append(new Option(column.title, column.title));
  }
  if (previous && [...select.options].some((option) => option.value === previous)) {
    select.value = previous;
  }
}

async function refreshRedmine() {
  state.redmine.loading = true;
  el('redmine-status').textContent = '接続中…';
  renderRedmineIssues([]);
  try {
    const status = await api.redmineStatus(true);
    state.redmine.status = status;
    if (!status.configured) {
      el('redmine-status').textContent =
        '未設定: 環境変数 REDMINE_URL / REDMINE_API_KEY を設定して再起動してください（/api/redmine/* は 503）';
      setRedmineEnabled(false);
      return;
    }
    const issues = await api.redmineIssues(redmineQuery());
    state.redmine.issues = issues;
    const total = status.totalOpenIssues;
    el('redmine-status').textContent =
      `${status.baseUrl}（project=${status.projectId || '全体'}）· 未クローズ ${total === null ? '?' : total} 件 · 候補 ${issues.length} 件`;
    setRedmineEnabled(true);
    renderRedmineIssues(issues);
  } catch (error) {
    state.redmine.status = null;
    el('redmine-status').textContent = error.code ? `${error.code}: ${error.message}` : error.message;
    setRedmineEnabled(false);
  } finally {
    state.redmine.loading = false;
  }
}

function setRedmineEnabled(enabled) {
  for (const id of ['redmine-refresh', 'redmine-import-selected', 'redmine-import-all']) {
    el(id).disabled = !enabled;
  }
}

function renderRedmineIssues(issues) {
  const list = el('redmine-issues');
  if (issues.length === 0) {
    const empty = document.createElement('p');
    empty.className = 'redmine-empty';
    empty.textContent = '該当する課題がありません';
    list.replaceChildren(empty);
    return;
  }
  list.replaceChildren(...issues.map((issue) => {
    const row = document.createElement('label');
    row.className = 'redmine-issue';
    row.setAttribute('role', 'listitem');

    const box = document.createElement('input');
    box.type = 'checkbox';
    box.value = String(issue.id);
    box.checked = !issue.imported;
    box.dataset.issueId = String(issue.id);

    const main = document.createElement('span');
    main.className = 'subject';
    main.textContent = `#${issue.id} ${issue.subject}`;

    const meta = document.createElement('span');
    meta.className = 'issue-meta';
    for (const part of [issue.project, issue.tracker, issue.status, issue.priority, issue.assignee]) {
      if (part) meta.append(chip(part));
    }
    if (issue.dueDate) meta.append(chip(issue.dueDate));
    if (issue.imported) {
      const imported = chip('取込済');
      imported.classList.add('imported');
      meta.append(imported);
    }

    row.append(box, main, meta);
    if (issue.url) {
      const link = document.createElement('a');
      link.className = 'issue-link';
      link.href = issue.url;
      link.target = '_blank';
      link.rel = 'noopener noreferrer';
      link.textContent = '↗';
      link.addEventListener('click', (event) => event.stopPropagation());
      row.append(link);
    }
    return row;
  }));
}

function selectedIssueIds() {
  return [...el('redmine-issues').querySelectorAll('input[data-issue-id]:checked')]
    .map((box) => Number(box.dataset.issueId));
}

/** 取り込み実行。WIP 上限で弾かれた件は summary に載るのでそのまま表示する。 */
async function importFromRedmine(payload) {
  el('redmine-error').textContent = '';
  try {
    const summary = await api.redmineImport({
      ...payload,
      columnTitle: el('r-column').value || null,
      expectedVersion: state.board ? state.board.version : null,
    });
    await load({ quiet: true });
    const notes = [`指定 ${summary.requested} · 作成 ${summary.created} · 更新 ${summary.updated}`];
    if (summary.skipped > 0) notes.push(`変更なし ${summary.skipped}`);
    if (summary.wipSkipped > 0) notes.push(`WIP 上限でスキップ ${summary.wipSkipped}`);
    if (summary.failed > 0) notes.push(`失敗 ${summary.failed}`);
    if (summary.columnsCreated && summary.columnsCreated.length > 0) {
      notes.push(`列作成 ${summary.columnsCreated.join(',')}`);
    }
    setStatus(`Redmine: ${notes.join(' · ')}`, summary.failed > 0);
    const reasons = (summary.items || [])
      .filter((item) => item.outcome === 'WIP_SKIPPED' || item.outcome === 'FAILED')
      .map((item) => `#${item.sourceId}: ${item.reason || item.outcome}`);
    el('redmine-error').textContent = reasons.slice(0, 6).join(' / ');
    await refreshRedmine();
  } catch (error) {
    el('redmine-error').textContent = error.code ? `${error.code}: ${error.message}` : error.message;
    if (error.code === 'VERSION_CONFLICT') {
      await load({ quiet: true });
    }
  }
}

// ---------------------------------------------------------------- 初期化

function wire() {
  attachLaneDragTargets();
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

  // Redmine 連携（GET は読み取り、POST /api/redmine/import が変更側）
  el('redmine-import').addEventListener('click', openRedmineDialog);
  el('redmine-refresh').addEventListener('click', () => refreshRedmine());
  el('redmine-import-selected').addEventListener('click', () => {
    const ids = selectedIssueIds();
    if (ids.length === 0) {
      el('redmine-error').textContent = '取り込む課題にチェックを入れてください';
      return;
    }
    importFromRedmine({ issueIds: ids });
  });
  el('redmine-form').addEventListener('submit', (event) => {
    event.preventDefault();
    const params = redmineQuery();
    importFromRedmine({
      q: params.get('q') || null,
      status: params.get('status') || 'open',
      mine: el('r-mine').checked,
      limit: params.get('limit') ? Number(params.get('limit')) : null,
    });
  });
  for (const id of ['r-q', 'r-status', 'r-mine', 'r-limit']) {
    el(id).addEventListener('change', () => refreshRedmine());
  }
  el('r-q').addEventListener('keydown', (event) => {
    if (event.key === 'Enter') {
      event.preventDefault();
      refreshRedmine();
    }
  });

  // 他タブで更新された可能性が高いタイミングで取り込む（F9 の競合を減らす）。
  // ドラッグ中の再描画はドラッグ自体を潰すため、その間はスキップする。
  window.addEventListener('focus', () => {
    if (state.drag || state.laneDrag) {
      return;
    }
    if (!document.querySelector('dialog[open]')) {
      load({ quiet: true });
    }
  });
}

wire();
load();
