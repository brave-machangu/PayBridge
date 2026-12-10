'use strict';

// PayBridge dashboard. Talks to the existing REST API with relative URLs, so it works wherever
// Spring Boot serves this page. The API is the authority for every fee, total and status shown.

const MINIMUM_AMOUNT_CENTS = 1000;    // USD 10.00
const MAXIMUM_AMOUNT_CENTS = 100000;  // USD 1,000.00
const MINIMUM_FEE_CENTS = 200;        // USD 2.00
const HEALTH_CHECK_INTERVAL_MS = 30000;
const REQUEST_TIMEOUT_MS = 10000;

const usd = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' });
const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

const OFFLINE_MESSAGE = 'The PayBridge API is offline or its database is unavailable. Data cannot be loaded or changed until it is back.';

const elements = {};
const state = { api: 'checking', healthRequest: 0, creating: false, historyRequest: 0, cancelling: new Set() };

// ---------------------------------------------------------------------------------------------
// API access
// ---------------------------------------------------------------------------------------------

class ApiError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

async function request(method, path, body) {
  const options = { method, headers: { Accept: 'application/json' }, cache: 'no-store' };
  if (body !== undefined) {
    options.headers['Content-Type'] = 'application/json';
    options.body = JSON.stringify(body);
  }
  options.signal = AbortSignal.timeout(REQUEST_TIMEOUT_MS);

  let response;
  try {
    response = await fetch(path, options);
  } catch {
    throw new ApiError(0, 'The PayBridge API cannot be reached. Check that the application is running.');
  }

  const data = await readJson(response);
  if (!response.ok) {
    throw new ApiError(response.status, problemMessage(data, response.status));
  }
  return data;
}

/**
 * Wraps the data endpoints. A successful call proves the API and database are reachable, so it
 * clears any offline warning. A failure that may mean an outage (no response, or 503) is not
 * assumed: it triggers a health check, which is the only thing that can mark the API offline.
 */
async function trackApi(call) {
  try {
    const data = await call;
    state.healthRequest++;   // a health check started earlier must not overwrite this newer result
    setApiState('online');
    return data;
  } catch (error) {
    if (error.status === 0 || error.status === 503) {
      checkHealth();
    }
    throw error;
  }
}

async function readJson(response) {
  const contentType = response.headers.get('Content-Type') || '';
  if (!contentType.includes('json')) {
    return null;
  }
  try {
    return await response.json();
  } catch {
    return null;
  }
}

/** Uses the RFC 9457 Problem Details "detail" (or "title") the server returned, if any. */
function problemMessage(problem, status) {
  if (problem && typeof problem.detail === 'string' && problem.detail) {
    return problem.detail;
  }
  if (problem && typeof problem.title === 'string' && problem.title) {
    return problem.title;
  }
  return `The request failed (HTTP ${status}).`;
}

const api = {
  health: () => request('GET', 'health'),
  createTransfer: (transfer) => trackApi(request('POST', 'transfers', transfer)),
  cancelTransfer: (id) => trackApi(request('PATCH', `transfers/${encodeURIComponent(id)}/cancel`)),
  customerTransfers: (customerId, status) => {
    const query = status ? `?status=${encodeURIComponent(status)}` : '';
    return trackApi(request('GET', `customers/${encodeURIComponent(customerId)}/transfers${query}`));
  },
};

/** True only for a transfer object with the fields the API returns. */
function isTransfer(value) {
  return value !== null && typeof value === 'object'
    && Number.isSafeInteger(value.id) && value.id > 0
    && Number.isSafeInteger(value.customerId) && Number.isSafeInteger(value.recipientId)
    && ['amount', 'fee', 'total'].every((key) => typeof value[key] === 'number' && Number.isFinite(value[key]))
    && typeof value.status === 'string' && typeof value.createdAt === 'string';
}

// ---------------------------------------------------------------------------------------------
// Input parsing and the fee estimate (exact integer-cent arithmetic)
// ---------------------------------------------------------------------------------------------

/** Returns { value } for a positive whole number, or { error } describing the problem. */
function parsePositiveId(text, label) {
  const value = text.trim();
  if (value === '') {
    return { error: `${label} is required.` };
  }
  if (!/^\d+$/.test(value) || Number(value) < 1 || !Number.isSafeInteger(Number(value))) {
    return { error: `${label} must be a positive whole number.` };
  }
  return { value: Number(value) };
}

/** Parses a USD amount into whole cents without floating-point arithmetic. */
function parseAmountCents(text) {
  const value = text.trim();
  if (value === '') {
    return { error: 'Amount is required.' };
  }
  const match = /^(\d+)(?:\.(\d+))?$/.exec(value);
  if (!match) {
    return { error: 'Enter an amount such as 100 or 100.50.' };
  }
  const [, whole, fraction = ''] = match;
  if (fraction.length > 2) {
    return { error: 'Amount can have at most two decimal places.' };
  }
  const cents = whole.length > 7 ? Infinity : Number(whole) * 100 + Number(fraction.padEnd(2, '0'));
  if (cents < MINIMUM_AMOUNT_CENTS || cents > MAXIMUM_AMOUNT_CENTS) {
    return { error: 'Amount must be between USD 10.00 and USD 1,000.00.' };
  }
  return { value: cents };
}

/** fee = max(2.00, amount × 0.03), rounded HALF_UP to the cent. */
function estimateFeeCents(amountCents) {
  // 3% of the amount, in cents, is amountCents × 3 / 100. Adding 50 before the integer
  // division rounds a half cent up, matching the server's HALF_UP rounding.
  const percentageFee = Math.floor((amountCents * 3 + 50) / 100);
  return Math.max(MINIMUM_FEE_CENTS, percentageFee);
}

function centsToDecimalString(cents) {
  return `${Math.floor(cents / 100)}.${String(cents % 100).padStart(2, '0')}`;
}

function formatCents(cents) {
  return usd.format(Number(centsToDecimalString(cents)));
}

function formatMoney(value) {
  return usd.format(Number(value));
}

function formatDate(isoText) {
  const date = new Date(isoText);
  return Number.isNaN(date.getTime()) ? isoText : dateFormat.format(date);
}

// ---------------------------------------------------------------------------------------------
// Small UI helpers
// ---------------------------------------------------------------------------------------------

function setFieldError(input, errorElement, message) {
  errorElement.textContent = message || '';
  errorElement.hidden = !message;
  if (message) {
    input.setAttribute('aria-invalid', 'true');
  } else {
    input.removeAttribute('aria-invalid');
  }
}

function setBusy(button, busy, busyLabel) {
  if (busy) {
    if (button.getAttribute('aria-busy') !== 'true') {
      button.dataset.label = button.textContent;   // keep the original label only once
    }
    button.textContent = busyLabel;
  } else if (button.dataset.label) {
    button.textContent = button.dataset.label;
  }
  button.disabled = busy;
  button.setAttribute('aria-busy', String(busy));
}

function showToast(kind, message) {
  const toast = document.createElement('div');
  toast.className = `toast toast-${kind}`;
  toast.setAttribute('role', kind === 'error' ? 'alert' : 'status');

  const text = document.createElement('p');
  text.textContent = message;
  const close = document.createElement('button');
  close.type = 'button';
  close.textContent = 'Dismiss';
  close.addEventListener('click', () => toast.remove());

  toast.append(text, close);
  elements.toasts.append(toast);
  setTimeout(() => toast.remove(), kind === 'error' ? 10000 : 6000);
}

/** The single place that renders API health: header indicator and offline banner together. */
function setApiState(next, detail = '') {
  state.api = next;
  elements.apiStatus.dataset.state = next;
  elements.apiStatusText.textContent = { online: 'API Online', offline: 'API Offline' }[next] || 'Checking API…';
  elements.apiStatus.title = detail;
  const offline = next === 'offline';
  elements.offlineBanner.textContent = offline ? OFFLINE_MESSAGE : '';
  elements.offlineBanner.hidden = !offline;
}

// ---------------------------------------------------------------------------------------------
// Health
// ---------------------------------------------------------------------------------------------

async function checkHealth() {
  const requestNumber = ++state.healthRequest;   // only the newest result may change the state
  let next = 'offline';
  let detail = '';
  try {
    const health = await api.health();
    if (health && health.status === 'ok') {
      next = 'online';
    } else {
      detail = 'Unexpected /health response.';
    }
  } catch (error) {
    detail = error.message;
  }
  if (requestNumber === state.healthRequest) {
    setApiState(next, detail);
  }
}

// ---------------------------------------------------------------------------------------------
// Create transfer
// ---------------------------------------------------------------------------------------------

function updateEstimate() {
  const parsed = parseAmountCents(elements.amount.value);
  if (parsed.error) {
    elements.estimateFee.textContent = '—';
    elements.estimateTotal.textContent = '—';
    return;
  }
  const feeCents = estimateFeeCents(parsed.value);
  elements.estimateFee.textContent = formatCents(feeCents);
  elements.estimateTotal.textContent = formatCents(parsed.value + feeCents);
}

function readCreateForm() {
  const customer = parsePositiveId(elements.customerId.value, 'Customer ID');
  const recipient = parsePositiveId(elements.recipientId.value, 'Recipient ID');
  const amount = parseAmountCents(elements.amount.value);

  setFieldError(elements.customerId, elements.customerIdError, customer.error);
  setFieldError(elements.recipientId, elements.recipientIdError, recipient.error);
  setFieldError(elements.amount, elements.amountError, amount.error);

  const firstInvalid = [[customer, elements.customerId], [recipient, elements.recipientId], [amount, elements.amount]]
    .find(([result]) => result.error);
  if (firstInvalid) {
    firstInvalid[1].focus();
    return null;
  }
  // The amount is sent as a JSON number built from the validated decimal text, e.g. 100.5.
  return { customerId: customer.value, recipientId: recipient.value, amount: Number(centsToDecimalString(amount.value)) };
}

function clearCreateResult() {
  elements.createResult.replaceChildren();
  elements.createResult.hidden = true;
}

/** Builds the confirmation from the POST /transfers response; nothing is shown without one. */
function showCreateResult(transfer) {
  const title = document.createElement('p');
  title.className = 'result-title';
  title.textContent = `Transfer #${transfer.id} created`;

  const list = document.createElement('dl');
  for (const [label, value] of [['Amount', formatMoney(transfer.amount)], ['Fee', formatMoney(transfer.fee)],
    ['Total', formatMoney(transfer.total)], ['Status', transfer.status]]) {
    const row = document.createElement('div');
    const term = document.createElement('dt');
    term.textContent = label;
    const detail = document.createElement('dd');
    detail.textContent = value;
    row.append(term, detail);
    list.append(row);
  }

  const note = document.createElement('p');
  note.className = 'field-hint';
  note.textContent = 'Values confirmed by the PayBridge API.';

  elements.createResult.replaceChildren(title, list, note);
  elements.createResult.hidden = false;
}

function showCreateError(message) {
  elements.createError.textContent = message;
  elements.createError.hidden = false;
}

async function handleCreate(event) {
  event.preventDefault();
  if (state.creating) {
    return;
  }
  elements.createError.hidden = true;
  clearCreateResult();
  const transfer = readCreateForm();
  if (!transfer) {
    return;
  }

  state.creating = true;
  setBusy(elements.createButton, true, 'Creating…');
  try {
    const created = await api.createTransfer(transfer);
    if (!isTransfer(created)) {
      showCreateError('PayBridge returned an unexpected response, so the transfer cannot be confirmed here. '
        + 'Check the transfer history before trying again.');
      await loadHistory();
      return;
    }
    showCreateResult(created);
    showToast('success', `Transfer #${created.id} created: total ${formatMoney(created.total)}.`);
    elements.amount.value = '';
    updateEstimate();
    // Show the new transfer in the history table.
    elements.historyCustomer.value = String(created.customerId);
    elements.historyStatus.value = '';
    await loadHistory();
  } catch (error) {
    clearCreateResult();
    showCreateError(error.message);
  } finally {
    state.creating = false;
    setBusy(elements.createButton, false);
  }
}

// ---------------------------------------------------------------------------------------------
// Transfer history and cancellation
// ---------------------------------------------------------------------------------------------

function cell(text, className) {
  const td = document.createElement('td');
  td.textContent = text;
  if (className) {
    td.className = className;
  }
  return td;
}

function buildRow(transfer) {
  const row = document.createElement('tr');

  const statusCell = document.createElement('td');
  const badge = document.createElement('span');
  badge.className = `badge badge-${transfer.status}`;
  badge.textContent = transfer.status;
  statusCell.append(badge);

  const dateCell = document.createElement('td');
  const time = document.createElement('time');
  time.dateTime = transfer.createdAt;
  time.title = transfer.createdAt;
  time.textContent = formatDate(transfer.createdAt);
  dateCell.append(time);

  const actionCell = document.createElement('td');
  if (transfer.status === 'PENDING') {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'button button-secondary button-small';
    button.textContent = 'Cancel';
    button.dataset.transferId = String(transfer.id);
    button.setAttribute('aria-label', `Cancel transfer ${transfer.id}`);
    actionCell.append(button);
  } else {
    const none = document.createElement('span');
    none.className = 'no-action';
    none.textContent = '—';
    none.title = 'Only pending transfers can be cancelled';
    actionCell.append(none);
  }

  row.append(
    cell(`#${transfer.id}`),
    cell(String(transfer.customerId)),
    cell(String(transfer.recipientId)),
    cell(formatMoney(transfer.amount), 'numeric'),
    cell(formatMoney(transfer.fee), 'numeric'),
    cell(formatMoney(transfer.total), 'numeric'),
    statusCell,
    dateCell,
    actionCell,
  );
  return row;
}

function setHistoryMessage(message, kind) {
  elements.historyMessage.textContent = message;
  elements.historyMessage.dataset.kind = kind || 'info';
}

async function loadHistory() {
  const customer = parsePositiveId(elements.historyCustomer.value, 'Customer ID');
  setFieldError(elements.historyCustomer, elements.historyCustomerError, customer.error);
  if (customer.error) {
    return;
  }
  const status = elements.historyStatus.value;
  const requestNumber = ++state.historyRequest;   // ignore responses that arrive out of order

  elements.historyTable.setAttribute('aria-busy', 'true');
  setBusy(elements.historyButton, true, 'Loading…');
  setHistoryMessage('Loading transfers…');
  try {
    const transfers = await api.customerTransfers(customer.value, status);
    if (requestNumber !== state.historyRequest) {
      return;
    }
    elements.historyBody.replaceChildren(...transfers.map(buildRow));
    const filter = status ? ` with status ${status}` : '';
    elements.historyCaption.textContent = `Transfers for customer ${customer.value}${filter}, newest first`;
    setHistoryMessage(transfers.length === 0 ? `Customer ${customer.value} has no transfers${filter}.` : '');
  } catch (error) {
    if (requestNumber !== state.historyRequest) {
      return;
    }
    elements.historyBody.replaceChildren();
    // Reported in the table, separately from the health indicator in the header.
    setHistoryMessage(`Transfer history could not be loaded: ${error.message}`, 'error');
  } finally {
    if (requestNumber === state.historyRequest) {
      elements.historyTable.setAttribute('aria-busy', 'false');
      setBusy(elements.historyButton, false);
    }
  }
}

async function handleCancel(button) {
  const id = button.dataset.transferId;
  if (state.cancelling.has(id)) {
    return;
  }
  state.cancelling.add(id);
  setBusy(button, true, 'Cancelling…');
  try {
    const cancelled = await api.cancelTransfer(id);
    showToast('success', `Transfer #${cancelled.id} cancelled.`);
  } catch (error) {
    showToast('error', error.message);
  } finally {
    state.cancelling.delete(id);
    await loadHistory();
  }
}

// ---------------------------------------------------------------------------------------------
// Start-up
// ---------------------------------------------------------------------------------------------

function init() {
  const byId = (id) => document.getElementById(id);
  Object.assign(elements, {
    apiStatus: byId('api-status'),
    apiStatusText: byId('api-status-text'),
    offlineBanner: byId('offline-banner'),
    refreshAll: byId('refresh-all'),
    createForm: byId('create-form'),
    customerId: byId('customer-id'),
    customerIdError: byId('customer-id-error'),
    recipientId: byId('recipient-id'),
    recipientIdError: byId('recipient-id-error'),
    amount: byId('amount'),
    amountError: byId('amount-error'),
    estimateFee: byId('estimate-fee'),
    estimateTotal: byId('estimate-total'),
    createError: byId('create-error'),
    createButton: byId('create-button'),
    createResult: byId('create-result'),
    historyForm: byId('history-form'),
    historyCustomer: byId('history-customer'),
    historyCustomerError: byId('history-customer-error'),
    historyStatus: byId('history-status'),
    historyButton: byId('history-button'),
    historyTable: byId('history-table'),
    historyCaption: byId('history-caption'),
    historyBody: byId('history-body'),
    historyMessage: byId('history-message'),
    toasts: byId('toasts'),
  });

  elements.createForm.addEventListener('submit', handleCreate);
  elements.amount.addEventListener('input', () => {
    updateEstimate();
    setFieldError(elements.amount, elements.amountError, '');
  });
  for (const [input, error] of [[elements.customerId, elements.customerIdError], [elements.recipientId, elements.recipientIdError]]) {
    input.addEventListener('input', () => setFieldError(input, error, ''));
  }

  elements.historyForm.addEventListener('submit', (event) => {
    event.preventDefault();
    loadHistory();
  });
  elements.historyStatus.addEventListener('change', loadHistory);
  elements.historyBody.addEventListener('click', (event) => {
    const button = event.target.closest('button[data-transfer-id]');
    if (button) {
      handleCancel(button);
    }
  });

  elements.refreshAll.addEventListener('click', async () => {
    setBusy(elements.refreshAll, true, 'Refreshing…');
    await Promise.all([checkHealth(), loadHistory()]);
    setBusy(elements.refreshAll, false);
  });

  resetTransientState();
  checkHealth();
  loadHistory();
  setInterval(checkHealth, HEALTH_CHECK_INTERVAL_MS);

  // A page restored from the back/forward cache keeps its old DOM: clear it and reload live data.
  window.addEventListener('pageshow', (event) => {
    if (event.persisted) {
      resetTransientState();
      checkHealth();
      loadHistory();
    }
  });
}

/** Start-up state: no confirmation, no error, no notifications, health not yet known. */
function resetTransientState() {
  clearCreateResult();
  elements.createError.hidden = true;
  elements.toasts.replaceChildren();
  setApiState('checking');
}

document.addEventListener('DOMContentLoaded', init);
