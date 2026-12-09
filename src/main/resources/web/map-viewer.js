(function () {
  'use strict';

  /**
   * Atrain 互動式路網圖檢視器模組。
   * 負責 2D 平移縮放、雙指捏合、路線圖例高亮篩選、車站 Tooltip、鄰站導覽與即時看板預覽。
   */
  window.createAtrainMapViewer = function createAtrainMapViewer(opts) {
    const viewport = document.getElementById('viewport');
    const stage = document.getElementById('map-stage');
    const detailPanel = document.getElementById('detail-panel');
    const searchInput = document.getElementById('search-input');
    const searchResults = document.getElementById('search-results');
    const zoomBadge = document.getElementById('zoom-badge');
    const legendOverlay = document.getElementById('map-legend-overlay');
    const legendListEl = document.getElementById('legend-line-list');
    const legendStatsEl = document.getElementById('legend-stats');
    const toggleLegendBtn = document.getElementById('toggle-legend-btn');
    const activeLineChip = document.getElementById('active-line-chip');
    const activeLineNameEl = document.getElementById('active-line-name');
    const clearLineFilterBtn = document.getElementById('clear-line-filter');
    const tooltipEl = document.getElementById('map-tooltip');

    const mapState = {
      scale: 1,
      tx: 0,
      ty: 0,
      selectedStopId: null,
      lockedLineId: null,
      hoverLineId: null,
      linesData: [],
      stopsById: {},
      signPreviewDir: 'forward'
    };

    // 計算地圖主區域（排除右側靜態圖例 x=910..1175，讓畫布滿版置中）
    function getMapContentBounds() {
      const svg = stage.querySelector('svg');
      const hasLegend = svg && svg.querySelector('#legend-panel');
      if (hasLegend) {
        return { x: 24, y: 30, w: 866, h: 740 };
      }
      return { x: 0, y: 0, w: 1200, h: 800 };
    }

    function applyTransform(smooth) {
      if (smooth && !window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
        stage.style.transition = 'transform 0.22s cubic-bezier(0.22, 1, 0.36, 1)';
        clearTimeout(applyTransform._t);
        applyTransform._t = setTimeout(() => { stage.style.transition = ''; }, 240);
      } else {
        stage.style.transition = '';
      }
      stage.style.transform = `translate(${mapState.tx}px, ${mapState.ty}px) scale(${mapState.scale})`;
      const s = mapState.scale;
      if (zoomBadge) zoomBadge.textContent = Math.round(s * 100) + '%';
      viewport.classList.toggle('zoom-far', s < 0.7);
    }

    function fitView(smooth) {
      const vw = viewport.clientWidth || 1000;
      const vh = viewport.clientHeight || 720;
      const b = getMapContentBounds();
      mapState.scale = Math.max(0.35, Math.min(vw / b.w, vh / b.h) * 0.92);
      mapState.tx = (vw - b.w * mapState.scale) / 2 - b.x * mapState.scale;
      mapState.ty = (vh - b.h * mapState.scale) / 2 - b.y * mapState.scale;
      applyTransform(smooth);
    }

    function zoomAt(factor, cx, cy, smooth) {
      const next = Math.max(0.25, Math.min(8, mapState.scale * factor));
      const ratio = next / mapState.scale;
      mapState.tx = cx - (cx - mapState.tx) * ratio;
      mapState.ty = cy - (cy - mapState.ty) * ratio;
      mapState.scale = next;
      applyTransform(smooth);
    }

    function panToSvgPoint(sx, sy, minScale) {
      const vw = viewport.clientWidth || 1000;
      const vh = viewport.clientHeight || 720;
      if (minScale) {
        mapState.scale = Math.max(mapState.scale, minScale);
      }
      mapState.tx = vw / 2 - sx * mapState.scale;
      mapState.ty = vh / 2 - sy * mapState.scale;
      applyTransform(true);
    }

    function fitToLine(lineId) {
      const nodes = Array.from(stage.querySelectorAll('.station')).filter(n => {
        const ids = (n.dataset.lineIds || '').split(',').filter(Boolean);
        return ids.includes(lineId);
      });
      if (nodes.length === 0) return;
      let minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity;
      nodes.forEach(n => {
        const x = parseFloat(n.dataset.x);
        const y = parseFloat(n.dataset.y);
        if (!isNaN(x) && !isNaN(y)) {
          minX = Math.min(minX, x);
          maxX = Math.max(maxX, x);
          minY = Math.min(minY, y);
          maxY = Math.max(maxY, y);
        }
      });
      if (!isFinite(minX)) return;
      const pad = 90;
      const bw = Math.max(160, (maxX - minX) + pad * 2);
      const bh = Math.max(140, (maxY - minY) + pad * 2);
      const vw = viewport.clientWidth || 1000;
      const vh = viewport.clientHeight || 720;
      mapState.scale = Math.max(0.45, Math.min(2.6, Math.min(vw / bw, vh / bh) * 0.9));
      const cx = (minX + maxX) * 0.5;
      const cy = (minY + maxY) * 0.5;
      mapState.tx = vw / 2 - cx * mapState.scale;
      mapState.ty = vh / 2 - cy * mapState.scale;
      applyTransform(true);
    }

    // --- Pointer Events 拖曳與雙指捏合縮放 ---
    const activePointers = new Map();
    let dragging = false;
    let moved = false;
    let startX = 0;
    let startY = 0;
    let lastPinchDist = 0;

    viewport.addEventListener('wheel', (e) => {
      e.preventDefault();
      const rect = viewport.getBoundingClientRect();
      zoomAt(e.deltaY < 0 ? 1.14 : 0.88, e.clientX - rect.left, e.clientY - rect.top, false);
    }, { passive: false });

    viewport.addEventListener('pointerdown', (e) => {
      if (e.target.closest('#map-legend-overlay')) return;
      if (e.button !== 0 && e.pointerType === 'mouse') return;
      activePointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
      if (activePointers.size === 1) {
        dragging = true;
        moved = false;
        startX = e.clientX - mapState.tx;
        startY = e.clientY - mapState.ty;
        viewport.classList.add('dragging');
      } else if (activePointers.size === 2) {
        dragging = false;
        const pts = Array.from(activePointers.values());
        lastPinchDist = Math.hypot(pts[0].x - pts[1].x, pts[0].y - pts[1].y);
      }
    });

    window.addEventListener('pointermove', (e) => {
      if (!activePointers.has(e.pointerId)) return;
      activePointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
      if (activePointers.size === 2) {
        const pts = Array.from(activePointers.values());
        const dist = Math.hypot(pts[0].x - pts[1].x, pts[0].y - pts[1].y);
        if (lastPinchDist > 0 && dist > 0) {
          const rect = viewport.getBoundingClientRect();
          const cx = (pts[0].x + pts[1].x) * 0.5 - rect.left;
          const cy = (pts[0].y + pts[1].y) * 0.5 - rect.top;
          zoomAt(dist / lastPinchDist, cx, cy, false);
          moved = true;
        }
        lastPinchDist = dist;
        return;
      }
      if (!dragging) return;
      const nx = e.clientX - startX;
      const ny = e.clientY - startY;
      if (Math.abs(nx - mapState.tx) > 3 || Math.abs(ny - mapState.ty) > 3) moved = true;
      mapState.tx = nx;
      mapState.ty = ny;
      applyTransform(false);
    });

    function releasePointer(e) {
      activePointers.delete(e.pointerId);
      if (activePointers.size < 2) lastPinchDist = 0;
      if (activePointers.size === 0) {
        dragging = false;
        viewport.classList.remove('dragging');
      }
    }
    window.addEventListener('pointerup', releasePointer);
    window.addEventListener('pointercancel', releasePointer);

    viewport.addEventListener('dblclick', (e) => {
      if (e.target.closest('#map-legend-overlay') || e.target.closest('.station')) return;
      const rect = viewport.getBoundingClientRect();
      zoomAt(1.5, e.clientX - rect.left, e.clientY - rect.top, true);
    });

    // --- 路線高亮與篩選 ---
    function applyLineHighlight() {
      const targetId = mapState.hoverLineId || mapState.lockedLineId;
      const segments = stage.querySelectorAll('.route-segment, .route-glow');
      const stations = stage.querySelectorAll('.station');

      if (!targetId) {
        segments.forEach(el => el.classList.remove('is-dimmed', 'is-highlighted'));
        stations.forEach(el => el.classList.remove('is-dimmed', 'is-highlighted'));
      } else {
        segments.forEach(el => {
          const match = el.dataset.lineId === targetId;
          el.classList.toggle('is-dimmed', !match);
          el.classList.toggle('is-highlighted', match);
        });
        stations.forEach(el => {
          const ids = (el.dataset.lineIds || '').split(',').filter(Boolean);
          const match = ids.includes(targetId);
          el.classList.toggle('is-dimmed', !match);
          el.classList.toggle('is-highlighted', match);
        });
      }

      if (legendListEl) {
        legendListEl.querySelectorAll('.legend-line-btn').forEach(btn => {
          btn.classList.toggle('active', btn.dataset.lineId === mapState.lockedLineId);
        });
      }

      if (activeLineChip && activeLineNameEl) {
        if (mapState.lockedLineId) {
          const lineObj = mapState.linesData.find(l => l.id === mapState.lockedLineId);
          activeLineNameEl.textContent = '路線篩選：' + (lineObj ? (lineObj.displayName || lineObj.id) : mapState.lockedLineId);
          activeLineChip.classList.remove('hidden');
        } else {
          activeLineChip.classList.add('hidden');
        }
      }
    }

    function toggleLockLine(lineId) {
      if (mapState.lockedLineId === lineId) {
        mapState.lockedLineId = null;
        fitView(true);
      } else {
        mapState.lockedLineId = lineId;
        fitToLine(lineId);
      }
      applyLineHighlight();
    }

    if (clearLineFilterBtn) {
      clearLineFilterBtn.addEventListener('click', () => {
        mapState.lockedLineId = null;
        applyLineHighlight();
        fitView(true);
      });
    }

    if (toggleLegendBtn && legendOverlay) {
      toggleLegendBtn.addEventListener('click', () => {
        const collapsed = legendOverlay.classList.toggle('collapsed');
        toggleLegendBtn.setAttribute('aria-expanded', String(!collapsed));
        toggleLegendBtn.textContent = collapsed ? '顯示圖例' : '隱藏圖例';
      });
    }

    function renderLegend(data) {
      if (!legendListEl) return;
      const lines = data?.lines || [];
      const stops = data?.stops || [];
      mapState.linesData = lines;
      mapState.stopsById = {};
      stops.forEach(s => { mapState.stopsById[s.id] = s; });

      if (legendStatsEl) {
        legendStatsEl.textContent = `${lines.length} 條路線 ・ ${stops.length} 座車站`;
      }
      legendListEl.innerHTML = '';
      if (lines.length === 0) {
        const empty = document.createElement('div');
        empty.className = 'muted';
        empty.textContent = '尚未建立任何路線';
        legendListEl.appendChild(empty);
        return;
      }

      lines.forEach(line => {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'legend-line-btn' + (mapState.lockedLineId === line.id ? ' active' : '');
        btn.dataset.lineId = line.id;

        const swatch = document.createElement('span');
        swatch.className = 'legend-swatch';
        swatch.style.background = line.hexColor || '#09B579';

        const name = document.createElement('span');
        name.className = 'legend-name';
        name.textContent = line.displayName || line.id;

        const meta = document.createElement('span');
        meta.className = 'legend-meta';
        const cnt = Array.isArray(line.stopIds) ? line.stopIds.length : 0;
        meta.textContent = cnt + ' 站' + (line.circular ? ' ↻' : '');

        btn.append(swatch, name, meta);
        btn.addEventListener('mouseenter', () => {
          mapState.hoverLineId = line.id;
          applyLineHighlight();
        });
        btn.addEventListener('mouseleave', () => {
          mapState.hoverLineId = null;
          applyLineHighlight();
        });
        btn.addEventListener('click', () => toggleLockLine(line.id));
        legendListEl.appendChild(btn);
      });
    }

    // --- Tooltip 顯示與隱藏 ---
    function showTooltipForStation(node) {
      if (!tooltipEl || !node) return;
      const sx = parseFloat(node.dataset.x);
      const sy = parseFloat(node.dataset.y);
      if (isNaN(sx) || isNaN(sy)) return;

      const screenX = sx * mapState.scale + mapState.tx;
      const screenY = sy * mapState.scale + mapState.ty;

      tooltipEl.innerHTML = '';
      const title = document.createElement('div');
      title.className = 'tooltip-title';
      title.textContent = node.dataset.name || node.dataset.id;

      const sub = document.createElement('div');
      sub.className = 'tooltip-sub';
      const linesTxt = node.dataset.lines || '未加入路線';
      sub.textContent = `${linesTxt} · ${node.dataset.fare || '免費'}`;

      tooltipEl.append(title, sub);
      tooltipEl.classList.remove('hidden');

      const vw = viewport.clientWidth || 1000;
      const tw = tooltipEl.offsetWidth || 160;
      const th = tooltipEl.offsetHeight || 48;
      let left = screenX + 14;
      let top = screenY - th - 10;
      if (left + tw > vw - 12) left = screenX - tw - 14;
      if (top < 10) top = screenY + 16;

      tooltipEl.style.left = Math.max(8, left) + 'px';
      tooltipEl.style.top = Math.max(8, top) + 'px';
    }

    function hideTooltip() {
      if (tooltipEl) tooltipEl.classList.add('hidden');
    }

    // --- 右側站點詳情面板與鄰站導覽 ---
    function showMapStation(node) {
      if (!node) return;
      hideTooltip();
      stage.querySelectorAll('.station.selected').forEach(n => n.classList.remove('selected'));
      node.classList.add('selected');
      mapState.selectedStopId = node.dataset.id || null;

      document.getElementById('d-name').textContent = node.dataset.name || mapState.selectedStopId || '';
      document.getElementById('d-id').textContent = 'ID: ' + (mapState.selectedStopId || '');

      const linesWrap = document.getElementById('d-lines');
      linesWrap.innerHTML = '';
      const lineIds = (node.dataset.lineIds || '').split(',').filter(Boolean);
      const rawLines = (node.dataset.lines || '').split(',').map(s => s.trim()).filter(Boolean);
      if (lineIds.length === 0 && rawLines.length === 0) {
        const span = document.createElement('span');
        span.className = 'pill';
        span.textContent = '尚未加入路線';
        linesWrap.appendChild(span);
      } else {
        lineIds.forEach((lid, i) => {
          const lineObj = mapState.linesData.find(l => l.id === lid);
          const btn = document.createElement('button');
          btn.type = 'button';
          btn.className = 'pill pill-interactive';
          const dot = document.createElement('span');
          dot.className = 'pill-dot';
          dot.style.background = lineObj?.hexColor || '#38bdf8';
          btn.append(dot, document.createTextNode(lineObj?.displayName || rawLines[i] || lid));
          btn.title = '點擊於地圖高亮並縮放至此路線';
          btn.addEventListener('click', () => toggleLockLine(lid));
          linesWrap.appendChild(btn);
        });
      }

      document.getElementById('d-owner').textContent = node.dataset.owner || '系統公有';
      document.getElementById('d-public').textContent = node.dataset.public === 'false' ? '私人車站（僅限白名單）' : '公開車站（所有玩家可搭乘）';
      document.getElementById('d-fare').textContent = node.dataset.fare || '免費';
      document.getElementById('d-coords').textContent = `${node.dataset.world || 'world'} (${node.dataset.coords || '-'})`;

      renderNeighborNav(mapState.selectedStopId, lineIds);
      renderDetailSignPreview(mapState.selectedStopId);
      detailPanel.classList.remove('hidden');
    }

    function renderNeighborNav(stopId, lineIds) {
      const box = document.getElementById('d-neighbors');
      if (!box) return;
      box.innerHTML = '';
      if (!stopId || !lineIds.length || !mapState.linesData.length) {
        const empty = document.createElement('span');
        empty.className = 'muted';
        empty.textContent = '無沿線相鄰站點';
        box.appendChild(empty);
        return;
      }

      lineIds.forEach(lid => {
        const line = mapState.linesData.find(l => l.id === lid);
        if (!line || !Array.isArray(line.stopIds)) return;
        const idx = line.stopIds.indexOf(stopId);
        if (idx === -1) return;
        const len = line.stopIds.length;
        const prevId = idx > 0 ? line.stopIds[idx - 1] : (line.circular && len > 1 ? line.stopIds[len - 1] : null);
        const nextId = idx < len - 1 ? line.stopIds[idx + 1] : (line.circular && len > 1 ? line.stopIds[0] : null);

        const row = document.createElement('div');
        row.className = 'neighbor-row';
        const title = document.createElement('span');
        title.className = 'neighbor-line-tag';
        title.style.borderLeftColor = line.hexColor || '#38bdf8';
        title.textContent = line.displayName || line.id;
        row.appendChild(title);

        const btns = document.createElement('div');
        btns.className = 'neighbor-btns';
        [
          ['← ', prevId, '上一站'],
          [' →', nextId, '下一站']
        ].forEach(([arrow, targetId, label], dirIdx) => {
          if (!targetId) return;
          const targetStop = mapState.stopsById[targetId];
          const b = document.createElement('button');
          b.type = 'button';
          b.className = 'neighbor-btn';
          const name = targetStop?.displayName || targetId;
          b.textContent = dirIdx === 0 ? `← ${name}` : `${name} →`;
          b.title = `${label}：${name}`;
          b.addEventListener('click', () => focusStationById(targetId));
          btns.appendChild(b);
        });
        if (btns.children.length === 0) {
          const solo = document.createElement('span');
          solo.className = 'muted';
          solo.textContent = '單站';
          btns.appendChild(solo);
        }
        row.appendChild(btns);
        box.appendChild(row);
      });
    }

    async function renderDetailSignPreview(stopId) {
      const box = document.getElementById('d-sign-preview');
      if (!box || !stopId) return;
      box.textContent = '載入看板預覽中...';
      try {
        const res = await fetch(`/sign/${encodeURIComponent(stopId)}.svg?dir=${mapState.signPreviewDir}`, { cache: 'no-store' });
        if (res.ok) {
          box.innerHTML = await res.text();
        } else {
          box.textContent = '無法載入看板';
        }
      } catch (_) {
        box.textContent = '無法載入看板';
      }
    }

    document.querySelectorAll('.d-sign-dir-btn').forEach(btn => {
      btn.addEventListener('click', () => {
        mapState.signPreviewDir = btn.dataset.dir || 'forward';
        document.querySelectorAll('.d-sign-dir-btn').forEach(b => b.classList.toggle('active', b === btn));
        if (mapState.selectedStopId) renderDetailSignPreview(mapState.selectedStopId);
      });
    });

    function focusStationById(stopId) {
      const node = Array.from(stage.querySelectorAll('.station')).find(n => n.dataset.id === stopId);
      if (!node) return;
      const sx = parseFloat(node.dataset.x);
      const sy = parseFloat(node.dataset.y);
      if (!isNaN(sx) && !isNaN(sy)) {
        panToSvgPoint(sx, sy, 1.5);
      }
      showMapStation(node);
    }

    function bindMapStations() {
      stage.querySelectorAll('.station').forEach(node => {
        node.addEventListener('click', (e) => {
          if (moved) return;
          e.stopPropagation();
          showMapStation(node);
        });
        node.addEventListener('mouseenter', () => {
          if (!dragging) showTooltipForStation(node);
        });
        node.addEventListener('mouseleave', hideTooltip);
        node.addEventListener('focus', () => showTooltipForStation(node));
        node.addEventListener('blur', hideTooltip);
        node.addEventListener('keydown', (e) => {
          if (e.key === 'Enter' || e.key === ' ') {
            e.preventDefault();
            showMapStation(node);
          }
        });
      });

      stage.querySelectorAll('.route-segment').forEach(seg => {
        seg.style.cursor = 'pointer';
        seg.addEventListener('mouseenter', () => {
          mapState.hoverLineId = seg.dataset.lineId;
          applyLineHighlight();
        });
        seg.addEventListener('mouseleave', () => {
          mapState.hoverLineId = null;
          applyLineHighlight();
        });
        seg.addEventListener('click', (e) => {
          if (moved) return;
          e.stopPropagation();
          if (seg.dataset.lineId) toggleLockLine(seg.dataset.lineId);
        });
      });

      applyLineHighlight();
    }

    // --- 搜尋 ---
    searchInput.addEventListener('input', () => {
      const q = searchInput.value.trim().toLowerCase();
      searchResults.innerHTML = '';
      if (!q) { searchResults.style.display = 'none'; return; }
      const matches = Array.from(stage.querySelectorAll('.station')).filter(node => {
        const hay = `${node.dataset.name || ''} ${node.dataset.id || ''} ${node.dataset.lines || ''}`.toLowerCase();
        return hay.includes(q);
      }).slice(0, 12);
      if (!matches.length) { searchResults.style.display = 'none'; return; }
      matches.forEach(node => {
        const item = document.createElement('button');
        item.type = 'button';
        item.className = 'search-item';
        const left = document.createElement('span');
        left.textContent = node.dataset.name || node.dataset.id;
        const right = document.createElement('span');
        right.className = 'muted';
        right.textContent = node.dataset.lines || node.dataset.world || '';
        item.append(left, right);
        item.addEventListener('click', () => {
          searchResults.style.display = 'none';
          focusStationById(node.dataset.id);
        });
        searchResults.appendChild(item);
      });
      searchResults.style.display = 'block';
    });

    document.addEventListener('click', (e) => {
      if (!e.target.closest('.search-box')) {
        searchResults.style.display = 'none';
      }
    });

    // --- 工具列按鈕與快捷鍵 ---
    document.getElementById('zoom-in').addEventListener('click', () => zoomAt(1.25, viewport.clientWidth / 2, viewport.clientHeight / 2, true));
    document.getElementById('zoom-out').addEventListener('click', () => zoomAt(0.8, viewport.clientWidth / 2, viewport.clientHeight / 2, true));
    document.getElementById('zoom-reset').addEventListener('click', () => {
      mapState.lockedLineId = null;
      applyLineHighlight();
      fitView(true);
    });
    document.getElementById('close-panel').addEventListener('click', () => {
      detailPanel.classList.add('hidden');
      stage.querySelectorAll('.station.selected').forEach(n => n.classList.remove('selected'));
    });

    document.getElementById('goto-stop-editor').addEventListener('click', () => {
      if (mapState.selectedStopId && typeof opts?.onEditStop === 'function') {
        opts.onEditStop(mapState.selectedStopId);
      }
    });

    window.addEventListener('keydown', (e) => {
      if (e.key === 'Escape') {
        detailPanel.classList.add('hidden');
        hideTooltip();
        if (mapState.lockedLineId) {
          mapState.lockedLineId = null;
          applyLineHighlight();
        }
      }
    });

    window.addEventListener('resize', () => fitView(false));

    fitView(false);
    bindMapStations();

    return {
      fitView: () => fitView(true),
      bindMapStations,
      updateData: (data) => renderLegend(data)
    };
  };
})();
