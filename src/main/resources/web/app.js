(function () {
  'use strict';

  const state = {
    version: 0,
    baseData: null,
    draftStops: {},
    draftLines: {},
    draftSettings: {},
    dirtyStops: new Set(),
    dirtyLines: new Set(),
    dirtySettings: false,
    selectedStopId: null,
    selectedLineId: null,
    signScope: 'default',   // default | forward | return
    previewDir: 'forward',  // forward | return
    mapScale: 1,
    mapTx: 0,
    mapTy: 0
  };

  // DOM 參照
  const tabBtns = document.querySelectorAll('.tab-btn');
  const tabPanels = document.querySelectorAll('.tab-panel');
  const dirtyBadge = document.getElementById('dirty-badge');
  const discardBtn = document.getElementById('discard-btn');
  const saveSessionBtn = document.getElementById('save-session-btn');
  const applyBanner = document.getElementById('apply-banner');
  const applyCmdEl = document.getElementById('apply-cmd');
  const applyMetaEl = document.getElementById('apply-meta');
  const verBadge = document.getElementById('ver-badge');

  // --- 分頁切換 ---
  function switchTab(name) {
    tabBtns.forEach(b => {
      const active = b.dataset.tab === name;
      b.classList.toggle('active', active);
      b.setAttribute('aria-selected', String(active));
    });
    tabPanels.forEach(p => p.classList.toggle('active', p.id === 'tab-' + name));
    if (name === 'map' && mapViewer) {
      mapViewer.fitView();
    }
  }

  tabBtns.forEach(btn => {
    btn.addEventListener('click', () => switchTab(btn.dataset.tab));
  });

  // --- 資料載入 ---
  async function loadEditorState() {
    const res = await fetch('/api/editor/state', { cache: 'no-store' });
    if (!res.ok) return;
    const data = await res.json();
    state.version = data.version || 1;
    verBadge.textContent = 'v' + state.version;
    state.baseData = data;
    resetDrafts();
  }

  function resetDrafts() {
    state.draftStops = {};
    state.draftLines = {};
    state.draftSettings = structuredClone(state.baseData?.settings || {});
    (state.baseData?.stops || []).forEach(s => {
      state.draftStops[s.id] = structuredClone(s);
    });
    (state.baseData?.lines || []).forEach(l => {
      state.draftLines[l.id] = structuredClone(l);
    });
    state.dirtyStops.clear();
    state.dirtyLines.clear();
    state.dirtySettings = false;
    updateDirtyUi();
    renderStopList();
    renderLineList();
    renderStopEditor();
    renderLineEditor();
    renderSettingsEditor();
    if (mapViewer) mapViewer.updateData(state.baseData);
  }

  function updateDirtyUi() {
    const total = state.dirtyStops.size + state.dirtyLines.size + (state.dirtySettings ? 1 : 0);
    dirtyBadge.textContent = `${total} 項變更`;
    dirtyBadge.classList.toggle('dirty', total > 0);
    discardBtn.disabled = total === 0;
    saveSessionBtn.disabled = total === 0;
  }

  function markStopDirty(stopId) {
    state.dirtyStops.add(stopId);
    updateDirtyUi();
    renderStopList();
  }

  function markLineDirty(lineId) {
    state.dirtyLines.add(lineId);
    updateDirtyUi();
    renderLineList();
  }

  function markSettingsDirty() {
    state.dirtySettings = true;
    updateDirtyUi();
  }

  discardBtn.addEventListener('click', () => {
    if (confirm('確定要捨棄所有未套用的變更嗎？')) {
      resetDrafts();
    }
  });

  // --- 產生 /tr apply 套用指令 ---
  saveSessionBtn.addEventListener('click', async () => {
    const payload = { stops: {}, lines: {}, settings: {} };
    state.dirtyStops.forEach(id => {
      if (state.draftStops[id]) {
        const stopPayload = { ...state.draftStops[id] };
        delete stopPayload.adminInfo;
        payload.stops[id] = stopPayload;
      }
    });
    state.dirtyLines.forEach(id => {
      if (state.draftLines[id]) payload.lines[id] = state.draftLines[id];
    });
    if (state.dirtySettings) {
      payload.settings = state.draftSettings;
    }

    saveSessionBtn.disabled = true;
    try {
      const res = await fetch('/api/editor/session', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload)
      });
      const data = await res.json();
      if (!res.ok) {
        alert('產生指令失敗：' + (data.error || res.statusText));
        updateDirtyUi();
        return;
      }
      applyCmdEl.textContent = data.command;
      const mins = Math.round((data.expiresInSeconds || 900) / 60);
      applyMetaEl.textContent = `(有效期限 ${mins} 分鐘，限管理員或終端機執行一次)`;
      applyBanner.classList.remove('hidden');
    } catch (e) {
      alert('網路錯誤：' + e.message);
    } finally {
      updateDirtyUi();
    }
  });

  document.getElementById('copy-cmd-btn').addEventListener('click', async () => {
    try {
      await navigator.clipboard.writeText(applyCmdEl.textContent);
      const btn = document.getElementById('copy-cmd-btn');
      btn.textContent = '已複製 ✔';
      setTimeout(() => { btn.textContent = '複製指令'; }, 1500);
    } catch (_) {}
  });
  document.getElementById('close-banner-btn').addEventListener('click', () => {
    applyBanner.classList.add('hidden');
  });

  // --- 站點列表與編輯器 ---
  const stopFilterEl = document.getElementById('stop-filter');
  const stopListEl = document.getElementById('stop-list');
  const stopPaneEl = document.getElementById('stop-editor-pane');

  stopFilterEl.addEventListener('input', renderStopList);

  function renderStopList() {
    const q = stopFilterEl.value.trim().toLowerCase();
    stopListEl.innerHTML = '';
    const stops = Object.values(state.draftStops);
    stops.filter(s => {
      if (!q) return true;
      return (s.displayName || '').toLowerCase().includes(q) || s.id.toLowerCase().includes(q);
    }).forEach(stop => {
      const li = document.createElement('li');
      li.className = 'entity-item' + (state.selectedStopId === stop.id ? ' active' : '');
      const left = document.createElement('span');
      left.className = 'entity-name';
      left.textContent = (state.dirtyStops.has(stop.id) ? '● ' : '') + (stop.displayName || stop.id);
      const right = document.createElement('span');
      right.className = 'entity-sub';
      right.textContent = stop.id;
      li.append(left, right);
      li.addEventListener('click', () => {
        state.selectedStopId = stop.id;
        renderStopList();
        renderStopEditor();
      });
      stopListEl.appendChild(li);
    });
  }

  function el(tag, attrs, text) {
    const node = document.createElement(tag);
    if (attrs) {
      Object.entries(attrs).forEach(([k, v]) => {
        if (k === 'class') node.className = v;
        else if (k === 'value') node.value = v;
        else node.setAttribute(k, v);
      });
    }
    if (text !== undefined) node.textContent = text;
    return node;
  }

  function addFormRow(table, label, contentNode) {
    const tr = document.createElement('tr');
    const th = el('th', null, label);
    const td = document.createElement('td');
    td.appendChild(contentNode);
    tr.append(th, td);
    table.appendChild(tr);
  }

  function renderStopEditor() {
    const stop = state.selectedStopId ? state.draftStops[state.selectedStopId] : null;
    if (!stop) {
      stopPaneEl.innerHTML = '<div class="empty-state">請從左側選擇一個站點進行編輯。</div>';
      return;
    }
    stopPaneEl.innerHTML = '';

    // 1. 站點招牌即時預覽與元件編輯
    const signHead = el('div', { class: 'section-head' }, `站點招牌 SVG 編輯 — ${stop.displayName} (${stop.id})`);
    stopPaneEl.appendChild(signHead);

    const previewWrap = el('div', { class: 'signboard-preview-wrap' });
    const controls = el('div', { class: 'signboard-controls' });

    const scopeGroup = el('div', { class: 'seg-group' });
    [['default', '共用預設 (Default)'], ['forward', '去程覆寫 (Forward)'], ['return', '回程覆寫 (Return)']].forEach(([sc, lbl]) => {
      const b = el('button', { type: 'button', class: 'seg-btn' + (state.signScope === sc ? ' active' : '') }, lbl);
      b.addEventListener('click', () => { state.signScope = sc; renderStopEditor(); });
      scopeGroup.appendChild(b);
    });

    const dirGroup = el('div', { class: 'seg-group' });
    [['forward', '預覽去程'], ['return', '預覽回程']].forEach(([d, lbl]) => {
      const b = el('button', { type: 'button', class: 'seg-btn' + (state.previewDir === d ? ' active' : '') }, lbl);
      b.addEventListener('click', () => { state.previewDir = d; renderStopEditor(); });
      dirGroup.appendChild(b);
    });

    controls.append(scopeGroup, dirGroup);
    const previewCanvas = el('div', { class: 'preview-canvas', id: 'sign-preview-box' }, '載入預覽中...');
    previewWrap.append(controls, previewCanvas);
    stopPaneEl.appendChild(previewWrap);

    if (!stop.signboard) stop.signboard = { default: {}, forward: {}, return: {} };
    if (!stop.signboard[state.signScope]) stop.signboard[state.signScope] = {};
    const profile = stop.signboard[state.signScope];

    const signTable = el('table', { class: 'form-table' });

    // 箭頭方向
    const arrowWrap = el('div', { class: 'field-inline' });
    const arrowSel = el('select');
    [['', 'auto (預設向左)'], ['left', '← 向左箭頭'], ['right', '→ 向右箭頭'], ['both', '↔ 雙向箭頭'], ['none', '▬ 無箭頭矩形']].forEach(([v, t]) => {
      const opt = el('option', { value: v }, t);
      if ((profile.arrowDirection || '') === v) opt.selected = true;
      arrowSel.appendChild(opt);
    });
    arrowSel.addEventListener('change', () => {
      profile.arrowDirection = arrowSel.value || null;
      markStopDirty(stop.id);
      refreshSignPreview(stop);
    });
    arrowWrap.appendChild(arrowSel);
    addFormRow(signTable, '箭頭方向', arrowWrap);

    // 看板文字元件
    const textFields = [
      ['platformLabel', '月台名稱', 'auto (預設第一月台)'],
      ['stationName', '主站名覆寫', 'auto (使用站點顯示名稱)'],
      ['subtitle', '英文副標題覆寫', 'auto (使用英文站名，填 - 強制隱藏)'],
      ['leftStopText', '路線條左側文字', 'auto (依箭頭方向自動帶入)'],
      ['rightStopText', '路線條右側文字', 'auto (依箭頭方向自動帶入)']
    ];
    textFields.forEach(([key, label, ph]) => {
      const wrap = el('div', { class: 'field-inline' });
      const inp = el('input', { type: 'text', placeholder: ph, value: profile[key] || '' });
      const autoBtn = el('button', { type: 'button', class: 'btn-auto' }, 'auto');
      inp.addEventListener('input', () => {
        profile[key] = inp.value.trim() === '' ? null : inp.value;
        markStopDirty(stop.id);
        refreshSignPreview(stop);
      });
      autoBtn.addEventListener('click', () => {
        inp.value = '';
        profile[key] = null;
        markStopDirty(stop.id);
        refreshSignPreview(stop);
      });
      wrap.append(inp, autoBtn);
      addFormRow(signTable, label, wrap);
    });

    // 中央方塊開關
    const cbWrap = el('div', { class: 'field-inline' });
    const cbSel = el('select');
    [['auto', 'auto (預設顯示)'], ['true', '顯示中央方塊'], ['false', '隱藏中央方塊']].forEach(([v, t]) => {
      const opt = el('option', { value: v }, t);
      const cur = profile.showCenterBlock === null || profile.showCenterBlock === undefined ? 'auto' : String(profile.showCenterBlock);
      if (cur === v) opt.selected = true;
      cbSel.appendChild(opt);
    });
    cbSel.addEventListener('change', () => {
      profile.showCenterBlock = cbSel.value === 'auto' ? null : (cbSel.value === 'true');
      markStopDirty(stop.id);
      refreshSignPreview(stop);
    });
    cbWrap.appendChild(cbSel);
    addFormRow(signTable, '中央方塊顯示', cbWrap);

    function resolveStopLineForDir(stop, dir) {
      const preferredId = dir === 'return' ? stop.returnLineId : stop.displayLineId;
      const lines = Object.values(state.draftLines);
      if (preferredId) {
        const hit = lines.find(l => l.id === preferredId);
        if (hit) return hit;
      }
      if (Array.isArray(stop.lineIds)) {
        for (const lid of stop.lineIds) {
          const hit = lines.find(l => l.id === lid);
          if (hit) return hit;
        }
      }
      return lines.find(l => Array.isArray(l.stopIds) && l.stopIds.includes(stop.id)) || null;
    }

    const effectiveLine = resolveStopLineForDir(stop, state.previewDir);
    const effectiveLineHex = (effectiveLine && effectiveLine.hexColor && /^#[0-9a-fA-F]{6}$/.test(effectiveLine.hexColor))
      ? effectiveLine.hexColor.toUpperCase()
      : '#09B579';

    // 看板顏色元件
    const colorFields = [
      ['barColor', '路線箭頭條顏色', effectiveLineHex, effectiveLine ? `auto (${effectiveLineHex} · ${effectiveLine.displayName || effectiveLine.id})` : `auto (${effectiveLineHex})`],
      ['barTextColor', '路線條文字顏色', '#FFFFFF'],
      ['centerBlockColor', '中央方塊顏色', '#F8EC44'],
      ['platformBgColor', '月台標籤底色', '#A8A8A8'],
      ['platformTextColor', '月台文字顏色', '#000000'],
      ['titleTextColor', '主站名文字顏色', '#000000'],
      ['subtitleTextColor', '副標題文字顏色', '#000000'],
      ['bgColor', '看板背景色', '#FFFFFF'],
      ['borderColor', '看板外框顏色', '#000000']
    ];
    colorFields.forEach(([key, label, defHex, customPh]) => {
      const wrap = el('div', { class: 'field-inline' });
      const picker = el('input', { type: 'color', value: profile[key] || defHex });
      const textInp = el('input', { type: 'text', placeholder: customPh || `auto (${defHex})`, value: profile[key] || '' });
      const autoBtn = el('button', { type: 'button', class: 'btn-auto' }, 'auto');
      picker.addEventListener('input', () => {
        const hex = picker.value.toUpperCase();
        textInp.value = hex;
        profile[key] = hex;
        markStopDirty(stop.id);
        refreshSignPreview(stop);
      });
      textInp.addEventListener('input', () => {
        const v = textInp.value.trim();
        if (!v) {
          profile[key] = null;
        } else if (/^#[0-9a-fA-F]{6}$/.test(v)) {
          profile[key] = v.toUpperCase();
          picker.value = v;
        }
        markStopDirty(stop.id);
        refreshSignPreview(stop);
      });
      autoBtn.addEventListener('click', () => {
        textInp.value = '';
        picker.value = defHex;
        profile[key] = null;
        markStopDirty(stop.id);
        refreshSignPreview(stop);
      });
      wrap.append(picker, textInp, autoBtn);
      addFormRow(signTable, label, wrap);
    });

    stopPaneEl.appendChild(signTable);

    // 2. 站點基本與路線資訊（含所有指令/GUI 可改欄位）
    stopPaneEl.appendChild(el('div', { class: 'section-head' }, '站點基本資訊與行車設定'));
    const basicTable = el('table', { class: 'form-table' });

    const bindStopText = (key, label, ph, triggersPreview) => {
      const wrap = el('div', { class: 'field-inline' });
      const inp = el('input', { type: 'text', placeholder: ph || '', value: stop[key] || '' });
      inp.addEventListener('input', () => {
        stop[key] = inp.value;
        markStopDirty(stop.id);
        if (triggersPreview) refreshSignPreview(stop);
      });
      wrap.appendChild(inp);
      addFormRow(basicTable, label, wrap);
    };

    bindStopText('displayName', '站點顯示名稱', '站名', true);
    bindStopText('englishName', '英文站名', '可留空', true);

    // 停靠秒數
    const dwellWrap = el('div', { class: 'field-inline' });
    const dwellInp = el('input', { type: 'number', min: '0', step: '0.5', value: String(stop.dwellSeconds ?? 4) });
    dwellInp.addEventListener('input', () => {
      stop.dwellSeconds = Math.max(0, parseFloat(dwellInp.value) || 0);
      markStopDirty(stop.id);
    });
    dwellWrap.append(dwellInp, el('span', { class: 'muted' }, '秒'));
    addFormRow(basicTable, '月台停靠時間', dwellWrap);

    // 去程/回程顯示路線
    const makeLineSelect = (key, label) => {
      const wrap = el('div', { class: 'field-inline' });
      const sel = el('select');
      sel.appendChild(el('option', { value: '' }, 'auto (預設第一條所屬路線)'));
      Object.values(state.draftLines).forEach(l => {
        const opt = el('option', { value: l.id }, `${l.displayName} (${l.id})`);
        if (stop[key] === l.id) opt.selected = true;
        sel.appendChild(opt);
      });
      sel.addEventListener('change', () => {
        stop[key] = sel.value || null;
        markStopDirty(stop.id);
        renderStopEditor();
      });
      wrap.appendChild(sel);
      addFormRow(basicTable, label, wrap);
    };
    makeLineSelect('displayLineId', '去程顯示路線');
    makeLineSelect('returnLineId', '回程顯示路線');

    bindStopText('infoPrev', '上一站 (手動文字)', '-', true);
    bindStopText('infoNext', '下一站 (手動文字)', '-', true);
    bindStopText('keyDirection', '行駛方向提示', '例如：北上 / 南下', false);

    // 重點站勾選
    const ksWrap = el('div', { class: 'check-grid' });
    const ksSet = new Set(stop.keyStations || []);
    Object.values(state.draftStops).filter(o => o.id !== stop.id).forEach(other => {
      const lbl = el('label', { class: 'check-item' });
      const cb = el('input', { type: 'checkbox' });
      cb.checked = ksSet.has(other.id);
      cb.addEventListener('change', () => {
        if (cb.checked) ksSet.add(other.id);
        else ksSet.delete(other.id);
        stop.keyStations = Array.from(ksSet);
        markStopDirty(stop.id);
      });
      lbl.append(cb, el('span', null, other.displayName || other.id));
      ksWrap.appendChild(lbl);
    });
    if (ksWrap.children.length === 0) ksWrap.textContent = '無其他站點';
    addFormRow(basicTable, '重點轉乘站', ksWrap);

    // 各路線發車行駛秒數
    const stopLines = (stop.lineIds || []).map(lid => state.draftLines[lid]).filter(Boolean);
    if (stopLines.length > 0) {
      const tsWrap = el('div', { class: 'prop-list' });
      if (!stop.travelSeconds) stop.travelSeconds = {};
      stopLines.forEach(l => {
        const row = el('div', { class: 'field-inline' });
        const defSec = state.baseData?.settings?.defaultSegmentSeconds || 30;
        const inp = el('input', { type: 'number', min: '0', step: '1', placeholder: `auto (${defSec}s)`, value: stop.travelSeconds[l.id] || '' });
        inp.addEventListener('input', () => {
          const val = parseInt(inp.value, 10);
          if (!inp.value || isNaN(val) || val <= 0) delete stop.travelSeconds[l.id];
          else stop.travelSeconds[l.id] = val;
          markStopDirty(stop.id);
        });
        row.append(el('span', { class: 'muted' }, `${l.displayName}:`), inp, el('span', { class: 'muted' }, '秒'));
        tsWrap.appendChild(row);
      });
      addFormRow(basicTable, '段間行駛秒數', tsWrap);
    }

    stopPaneEl.appendChild(basicTable);

    // 3. 權限與票價
    stopPaneEl.appendChild(el('div', { class: 'section-head' }, '車站存取權限與票價'));
    const fareTable = el('table', { class: 'form-table' });

    const pubWrap = el('div', { class: 'field-inline' });
    const pubSel = el('select');
    [['true', '公開車站（所有玩家可搭乘）'], ['false', '私人車站（僅限白名單）']].forEach(([v, t]) => {
      const opt = el('option', { value: v }, t);
      if (String(stop.publicAccess) === v) opt.selected = true;
      pubSel.appendChild(opt);
    });
    pubSel.addEventListener('change', () => {
      stop.publicAccess = pubSel.value === 'true';
      markStopDirty(stop.id);
    });
    pubWrap.appendChild(pubSel);
    addFormRow(fareTable, '存取權限', pubWrap);

    const wlWrap = el('div', { class: 'field-inline' });
    const wlInp = el('input', { type: 'text', placeholder: '玩家名稱或 UUID，以逗號分隔', value: (stop.allowedPlayers || []).join(', ') });
    wlInp.addEventListener('input', () => {
      stop.allowedPlayers = wlInp.value.split(',').map(s => s.trim()).filter(Boolean);
      markStopDirty(stop.id);
    });
    wlWrap.appendChild(wlInp);
    addFormRow(fareTable, '私人白名單', wlWrap);

    const fmWrap = el('div', { class: 'field-inline' });
    const fmSel = el('select');
    [['FREE', '免費 (FREE)'], ['FLAT', '固定票價 (FLAT)'], ['PER_BLOCK', '按距離計費 (PER_BLOCK)']].forEach(([v, t]) => {
      const opt = el('option', { value: v }, t);
      if ((stop.fareMode || 'FREE') === v) opt.selected = true;
      fmSel.appendChild(opt);
    });
    const amtInp = el('input', { type: 'number', min: '0', step: '0.5', value: String(stop.fareMode === 'PER_BLOCK' ? (stop.farePerBlock || 0) : (stop.flatFare || 0)) });
    fmSel.addEventListener('change', () => {
      stop.fareMode = fmSel.value;
      amtInp.value = String(stop.fareMode === 'PER_BLOCK' ? (stop.farePerBlock || 0) : (stop.flatFare || 0));
      markStopDirty(stop.id);
    });
    amtInp.addEventListener('input', () => {
      const v = Math.max(0, parseFloat(amtInp.value) || 0);
      if (stop.fareMode === 'PER_BLOCK') stop.farePerBlock = v;
      else stop.flatFare = v;
      markStopDirty(stop.id);
    });
    fmWrap.append(fmSel, amtInp);
    addFormRow(fareTable, '票價模式與金額', fmWrap);

    stopPaneEl.appendChild(fareTable);

    refreshSignPreview(stop);
  }

  function mergeProfileNonNull(target, source) {
    if (!source) return target;
    Object.entries(source).forEach(([k, v]) => {
      if (v !== null && v !== undefined && v !== '') {
        target[k] = v;
      }
    });
    return target;
  }

  let previewTimer = null;
  function refreshSignPreview(stop) {
    clearTimeout(previewTimer);
    previewTimer = setTimeout(async () => {
      const box = document.getElementById('sign-preview-box');
      if (!box) return;
      const mergedProfile = {};
      mergeProfileNonNull(mergedProfile, stop.signboard?.default);
      const dirKey = state.previewDir === 'return' ? 'return' : 'forward';
      mergeProfileNonNull(mergedProfile, stop.signboard?.[dirKey]);
      if (state.signScope === dirKey || state.signScope === 'default') {
        mergeProfileNonNull(mergedProfile, stop.signboard?.[state.signScope]);
      }
      const preferredLineId = dirKey === 'return' ? stop.returnLineId : stop.displayLineId;
      const lines = Object.values(state.draftLines);
      const effectiveLine = (preferredLineId && lines.find(l => l.id === preferredLineId))
        || (Array.isArray(stop.lineIds) ? stop.lineIds.map(id => lines.find(l => l.id === id)).find(Boolean) : null)
        || lines.find(l => Array.isArray(l.stopIds) && l.stopIds.includes(stop.id))
        || null;
      try {
        const res = await fetch('/api/sign/preview.svg', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            stopId: stop.id,
            dir: state.previewDir,
            displayName: stop.displayName,
            englishName: stop.englishName,
            infoPrev: stop.infoPrev,
            infoNext: stop.infoNext,
            displayLineId: stop.displayLineId || '',
            returnLineId: stop.returnLineId || '',
            lineColor: effectiveLine?.hexColor || '',
            profile: mergedProfile
          })
        });
        if (res.ok) {
          box.innerHTML = await res.text();
        }
      } catch (_) {}
    }, 120);
  }

  // --- 路線與區間時間編輯器 ---
  const lineFilterEl = document.getElementById('line-filter');
  const lineListEl = document.getElementById('line-list');
  const linePaneEl = document.getElementById('line-editor-pane');

  lineFilterEl.addEventListener('input', renderLineList);

  function computeStopDistance(fromId, toId) {
    const a = state.draftStops[fromId];
    const b = state.draftStops[toId];
    if (!a || !b) return 0;
    if (a.world && b.world && a.world !== b.world) return 0;
    if (typeof a.x !== 'number' || typeof b.x !== 'number') return 0;
    return Math.hypot(b.x - a.x, b.y - a.y, b.z - a.z);
  }

  function getLineSegments(line) {
    const stopIds = line.stopIds || [];
    const n = stopIds.length;
    if (n < 2) return [];
    const count = line.circular ? n : n - 1;
    const baseLine = (state.baseData?.lines || []).find(l => l.id === line.id);
    const orderUnchanged = baseLine
      && JSON.stringify(baseLine.stopIds || []) === JSON.stringify(stopIds)
      && Boolean(baseLine.circular) === Boolean(line.circular);

    const segments = [];
    for (let i = 0; i < count; i++) {
      const fromId = stopIds[i];
      const toId = stopIds[(i + 1) % n];
      let distance = 0;
      if (orderUnchanged && Array.isArray(line.segmentDistances) && typeof line.segmentDistances[i] === 'number' && line.segmentDistances[i] > 0) {
        distance = line.segmentDistances[i];
      } else {
        distance = computeStopDistance(fromId, toId);
      }
      segments.push({ index: i, fromId, toId, distance });
    }
    return segments;
  }

  function setStopLineTravelSeconds(stopId, lineId, seconds) {
    const stop = state.draftStops[stopId];
    if (!stop) return;
    if (!stop.travelSeconds) stop.travelSeconds = {};
    if (!seconds || isNaN(seconds) || seconds <= 0) {
      delete stop.travelSeconds[lineId];
    } else {
      stop.travelSeconds[lineId] = Math.round(seconds);
    }
    markStopDirty(stopId);
  }

  function renderLineList() {
    const q = lineFilterEl.value.trim().toLowerCase();
    lineListEl.innerHTML = '';
    Object.values(state.draftLines).filter(l => {
      if (!q) return true;
      return (l.displayName || '').toLowerCase().includes(q) || l.id.toLowerCase().includes(q);
    }).forEach(line => {
      const li = document.createElement('li');
      li.className = 'entity-item' + (state.selectedLineId === line.id ? ' active' : '');
      const left = el('span', { class: 'entity-name' }, (state.dirtyLines.has(line.id) ? '● ' : '') + (line.displayName || line.id));
      const right = el('span', { class: 'entity-sub' }, `${(line.stopIds || []).length} 站 | ${line.id}`);
      li.append(left, right);
      li.addEventListener('click', () => {
        state.selectedLineId = line.id;
        renderLineList();
        renderLineEditor();
      });
      lineListEl.appendChild(li);
    });
  }

  function renderLineEditor() {
    const line = state.selectedLineId ? state.draftLines[state.selectedLineId] : null;
    if (!line) {
      linePaneEl.innerHTML = '<div class="empty-state">請從左側選擇一條路線進行編輯。</div>';
      return;
    }
    linePaneEl.innerHTML = '';
    linePaneEl.appendChild(el('div', { class: 'section-head' }, `路線設定 — ${line.displayName} (${line.id})`));

    const table = el('table', { class: 'form-table' });

    const nameInp = el('input', { type: 'text', value: line.displayName || '' });
    nameInp.addEventListener('input', () => {
      line.displayName = nameInp.value;
      markLineDirty(line.id);
    });
    const nameWrap = el('div', { class: 'field-inline' });
    nameWrap.appendChild(nameInp);
    addFormRow(table, '路線顯示名稱', nameWrap);

    const colorWrap = el('div', { class: 'field-inline' });
    const colorPicker = el('input', { type: 'color', value: line.hexColor || '#09B579' });
    const colorInp = el('input', { type: 'text', value: line.color || '§a', placeholder: '例如 §a 或 #09B579' });
    colorPicker.addEventListener('input', () => {
      const hex = colorPicker.value.toUpperCase();
      line.hexColor = hex;
      line.color = hex;
      colorInp.value = hex;
      markLineDirty(line.id);
    });
    colorInp.addEventListener('input', () => {
      const raw = colorInp.value.trim();
      line.color = raw;
      if (/^#[0-9a-fA-F]{6}$/.test(raw)) {
        line.hexColor = raw.toUpperCase();
        colorPicker.value = raw;
      }
      markLineDirty(line.id);
    });
    colorWrap.append(colorPicker, colorInp);
    addFormRow(table, '路線顏色 (色碼/Hex)', colorWrap);

    const speedWrap = el('div', { class: 'field-inline' });
    const speedInp = el('input', { type: 'number', min: '0.05', max: '5.0', step: '0.05', value: String(line.maxSpeed ?? 0.35) });
    speedInp.addEventListener('input', () => {
      const v = parseFloat(speedInp.value);
      if (!isNaN(v) && v > 0) {
        line.maxSpeed = v;
        markLineDirty(line.id);
      }
    });
    const isCinematic = state.draftSettings?.cinematicTransit !== false;
    const speedHint = isCinematic
      ? '格/tick（僅傳統物理模式用；目前為平滑導引模式，請改用下方區間行駛秒數）'
      : '格/tick (預設 0.35，傳統物理模式整條路線速度)';
    speedWrap.append(speedInp, el('span', { class: 'muted' }, speedHint));
    addFormRow(table, '傳統物理速度', speedWrap);

    const circWrap = el('div', { class: 'field-inline' });
    const circSel = el('select');
    [['false', '單程往返 (非環線)'], ['true', '環狀線 (Circular)']].forEach(([v, t]) => {
      const opt = el('option', { value: v }, t);
      if (String(Boolean(line.circular)) === v) opt.selected = true;
      circSel.appendChild(opt);
    });
    circSel.addEventListener('change', () => {
      line.circular = circSel.value === 'true';
      markLineDirty(line.id);
    });
    circWrap.appendChild(circSel);
    addFormRow(table, '環線模式', circWrap);

    // 批次套用路線票價
    const bfWrap = el('div', { class: 'field-inline' });
    const bfSel = el('select');
    [['', '不變動各站票價'], ['FREE', '整條線設為免費 (FREE)'], ['FLAT', '整條線設為固定票價 (FLAT)'], ['PER_BLOCK', '整條線設為計程票價 (PER_BLOCK)']].forEach(([v, t]) => {
      const opt = el('option', { value: v }, t);
      if ((line.batchFare?.mode || '') === v) opt.selected = true;
      bfSel.appendChild(opt);
    });
    const bfAmt = el('input', { type: 'number', min: '0', step: '0.5', placeholder: '金額', value: line.batchFare?.amount ?? '0' });
    const updateBatchFare = () => {
      if (!bfSel.value) delete line.batchFare;
      else line.batchFare = { mode: bfSel.value, amount: Math.max(0, parseFloat(bfAmt.value) || 0) };
      markLineDirty(line.id);
    };
    bfSel.addEventListener('change', updateBatchFare);
    bfAmt.addEventListener('input', updateBatchFare);
    bfWrap.append(bfSel, bfAmt);
    addFormRow(table, '批次套用路線票價', bfWrap);

    linePaneEl.appendChild(table);

    // 段間行駛秒數管理（某段到某段 / 整條線統一 / 依區間長度比例換算）
    const segments = getLineSegments(line);
    const defSec = state.baseData?.settings?.defaultSegmentSeconds || 30;
    linePaneEl.appendChild(el('div', { class: 'section-head' }, '段間行駛秒數設定'));
    if (segments.length === 0) {
      linePaneEl.appendChild(el('div', { class: 'muted' }, '至少需要 2 個站點才能設定區間行駛時間。'));
    } else {
      const segToolTable = el('table', { class: 'form-table' });

      // 1. 整條線統一時間
      const uniWrap = el('div', { class: 'field-inline' });
      const uniInp = el('input', { type: 'number', min: '0', step: '1', placeholder: `留空 = auto (${defSec}s)` });
      const uniBtn = el('button', { type: 'button', class: 'btn-primary' }, '套用至全線各段');
      uniBtn.addEventListener('click', () => {
        const val = parseInt(uniInp.value, 10);
        const targetSec = (!uniInp.value || isNaN(val) || val <= 0) ? 0 : val;
        segments.forEach(seg => setStopLineTravelSeconds(seg.fromId, line.id, targetSec));
        renderLineEditor();
      });
      uniWrap.append(uniInp, el('span', { class: 'muted' }, '秒'), uniBtn);
      addFormRow(segToolTable, '整條線統一時間', uniWrap);

      // 2. 以某區間為基準依長度比例換算
      const ratioWrap = el('div', { class: 'field-inline' });
      const refSel = el('select');
      segments.forEach(seg => {
        const fName = state.draftStops[seg.fromId]?.displayName || seg.fromId;
        const tName = state.draftStops[seg.toId]?.displayName || seg.toId;
        const distTxt = seg.distance > 0 ? `${seg.distance.toFixed(1)} 格` : '無距離';
        refSel.appendChild(el('option', { value: String(seg.index) }, `#${seg.index + 1} ${fName} → ${tName} (${distTxt})`));
      });
      const getCurrentSegSec = (seg) => {
        const s = state.draftStops[seg.fromId];
        return (s?.travelSeconds && s.travelSeconds[line.id] > 0) ? s.travelSeconds[line.id] : defSec;
      };
      const refSecInp = el('input', { type: 'number', min: '1', step: '1', value: String(getCurrentSegSec(segments[0])) });
      refSel.addEventListener('change', () => {
        const seg = segments[parseInt(refSel.value, 10)];
        if (seg) refSecInp.value = String(getCurrentSegSec(seg));
      });
      const ratioBtn = el('button', { type: 'button', class: 'btn-primary' }, '依長度比例換算全線');
      const ratioMsg = el('span', { class: 'muted' }, '');
      ratioBtn.addEventListener('click', () => {
        const refSeg = segments[parseInt(refSel.value, 10)];
        const refSec = parseInt(refSecInp.value, 10);
        if (!refSeg || refSeg.distance <= 0) {
          ratioMsg.textContent = '基準區間缺少距離資料，無法換算';
          return;
        }
        if (isNaN(refSec) || refSec <= 0) {
          ratioMsg.textContent = '基準秒數須大於 0';
          return;
        }
        let updated = 0;
        segments.forEach(seg => {
          if (seg.distance > 0) {
            const calc = Math.max(1, Math.round(refSec * (seg.distance / refSeg.distance)));
            setStopLineTravelSeconds(seg.fromId, line.id, calc);
            updated++;
          }
        });
        renderLineEditor();
        showToast(`已依基準區間長度比例換算並套用 ${updated} 段行駛時間`);
      });
      ratioWrap.append(refSel, el('span', { class: 'muted' }, '基準秒數:'), refSecInp, el('span', { class: 'muted' }, '秒'), ratioBtn, ratioMsg);
      addFormRow(segToolTable, '依長度比例換算', ratioWrap);

      linePaneEl.appendChild(segToolTable);

      // 3. 個別區間調整列表
      const segUl = el('ul', { class: 'order-list' });
      segments.forEach(seg => {
        const fStop = state.draftStops[seg.fromId];
        const tStop = state.draftStops[seg.toId];
        const fName = fStop?.displayName || seg.fromId;
        const tName = tStop?.displayName || seg.toId;
        const distTxt = seg.distance > 0 ? `${seg.distance.toFixed(1)} 格` : '距離未知';
        const row = el('li', { class: 'order-row' });
        row.appendChild(el('span', null, `#${seg.index + 1} ${fName} → ${tName} (${distTxt})`));
        const acts = el('div', { class: 'field-inline' });
        const curVal = fStop?.travelSeconds?.[line.id] || '';
        const secInp = el('input', { type: 'number', min: '0', step: '1', placeholder: `auto (${defSec}s)`, value: curVal });
        secInp.addEventListener('input', () => {
          const val = parseInt(secInp.value, 10);
          setStopLineTravelSeconds(seg.fromId, line.id, (!secInp.value || isNaN(val) || val <= 0) ? 0 : val);
        });
        acts.append(secInp, el('span', { class: 'muted' }, '秒'));
        row.appendChild(acts);
        segUl.appendChild(row);
      });
      linePaneEl.appendChild(segUl);
      linePaneEl.appendChild(el('div', { class: 'muted' }, '提示：若回程未個別設定，系統會自動對稱套用同一區間的行駛秒數。'));
    }

    // 站點順序與增刪
    linePaneEl.appendChild(el('div', { class: 'section-head' }, '沿線站點順序'));
    const orderUl = el('ul', { class: 'order-list' });
    const stopIds = line.stopIds || [];
    if (stopIds.length === 0) {
      orderUl.appendChild(el('li', { class: 'order-row muted' }, '尚未加入任何站點'));
    } else {
      stopIds.forEach((sid, idx) => {
        const sObj = state.draftStops[sid];
        const row = el('li', { class: 'order-row' });
        row.appendChild(el('span', null, `#${idx + 1} ${sObj ? sObj.displayName : sid} (${sid})`));
        const acts = el('div', { class: 'order-actions' });
        const upBtn = el('button', { type: 'button' }, '▲');
        upBtn.disabled = idx === 0;
        upBtn.addEventListener('click', () => {
          [stopIds[idx - 1], stopIds[idx]] = [stopIds[idx], stopIds[idx - 1]];
          markLineDirty(line.id);
          renderLineEditor();
        });
        const downBtn = el('button', { type: 'button' }, '▼');
        downBtn.disabled = idx === stopIds.length - 1;
        downBtn.addEventListener('click', () => {
          [stopIds[idx], stopIds[idx + 1]] = [stopIds[idx + 1], stopIds[idx]];
          markLineDirty(line.id);
          renderLineEditor();
        });
        const rmBtn = el('button', { type: 'button', class: 'btn-danger' }, '移除');
        rmBtn.addEventListener('click', () => {
          stopIds.splice(idx, 1);
          markLineDirty(line.id);
          renderLineEditor();
        });
        acts.append(upBtn, downBtn, rmBtn);
        row.appendChild(acts);
        orderUl.appendChild(row);
      });
    }
    linePaneEl.appendChild(orderUl);

    const addWrap = el('div', { class: 'field-inline' });
    const addSel = el('select');
    Object.values(state.draftStops).filter(s => !stopIds.includes(s.id)).forEach(s => {
      addSel.appendChild(el('option', { value: s.id }, `${s.displayName} (${s.id})`));
    });
    const addBtn = el('button', { type: 'button', class: 'btn-primary' }, '加入站點');
    addBtn.disabled = addSel.options.length === 0;
    addBtn.addEventListener('click', () => {
      if (!addSel.value) return;
      stopIds.push(addSel.value);
      markLineDirty(line.id);
      renderLineEditor();
    });
    addWrap.append(addSel, addBtn);
    linePaneEl.appendChild(addWrap);
  }

  // --- 全域系統設定 ---
  function renderSettingsEditor() {
    const pane = document.getElementById('settings-editor-pane');
    pane.innerHTML = '';
    pane.appendChild(el('div', { class: 'section-head' }, '全域系統開關 (對應箱子 GUI 主選單)'));
    const table = el('table', { class: 'form-table' });

    const addBoolRow = (key, label, desc) => {
      const wrap = el('div', { class: 'field-inline' });
      const cb = el('input', { type: 'checkbox' });
      cb.checked = Boolean(state.draftSettings[key]);
      cb.addEventListener('change', () => {
        state.draftSettings[key] = cb.checked;
        markSettingsDirty();
      });
      wrap.append(cb, el('span', { class: 'muted' }, desc));
      addFormRow(table, label, wrap);
    };

    addBoolRow('cinematicCountdown', '列車到站倒數 (ActionBar)', '行駛中於玩家 ActionBar 顯示剩餘到站秒數');
    addBoolRow('hangRailEnabled', '懸吊鐵軌系統', '允許列車在懸吊方塊下方軌道行駛');
    pane.appendChild(table);
  }

  // --- 互動式路網圖 (委派至 map-viewer.js) ---
  const stage = document.getElementById('map-stage');
  const mapViewer = window.createAtrainMapViewer({
    onEditStop: (stopId) => {
      state.selectedStopId = stopId;
      switchTab('stops');
      renderStopList();
      renderStopEditor();
    }
  });

  async function reloadMapSvg(forceVersion) {
    const res = await fetch('/map.svg', { cache: 'no-store' });
    if (!res.ok) return;
    stage.innerHTML = await res.text();
    if (typeof forceVersion === 'number') {
      state.version = forceVersion;
      verBadge.textContent = 'v' + state.version;
    }
    mapViewer.bindMapStations();
  }

  document.getElementById('refresh-btn').addEventListener('click', async () => {
    await reloadMapSvg();
    if (state.dirtyStops.size === 0 && state.dirtyLines.size === 0 && !state.dirtySettings) {
      await loadEditorState();
    }
  });

  setInterval(async () => {
    try {
      const res = await fetch('/api/version', { cache: 'no-store' });
      if (!res.ok) return;
      const data = await res.json();
      if (typeof data.version === 'number' && data.version !== state.version) {
        await reloadMapSvg(data.version);
        if (state.dirtyStops.size === 0 && state.dirtyLines.size === 0 && !state.dirtySettings) {
          await loadEditorState();
        }
      }
    } catch (_) {}
  }, 10000);

  // 初始化
  loadEditorState();
  const params = new URLSearchParams(window.location.search);
  if (params.get('tab') === 'editor') {
    switchTab('stops');
  }
})();
