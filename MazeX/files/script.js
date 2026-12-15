/* Maze Explorer - frontend.
 *
 * This file only draws things and talks to the Java server.
 * ALL maze generation and path finding happens in Java.
 *
 * Flow:  Generate  -> GET  /api/maze    (Java builds the maze)
 *        Find path -> POST /api/solve   (Java runs BFS or DFS, we animate the answer)
 *        Compare   -> POST /api/compare (Java runs both on the same maze)
 */
(() => {
  'use strict';

  // How long the "explored cells" animation takes. Time = cells x msPerCell, but never
  // more than maxMs, so big mazes do not feel slow. "Instant" skips the animation.
  const SPEEDS = {
    relaxed: { msPerCell: 20, maxMs: 6000 },
    normal:  { msPerCell: 8,  maxMs: 3000 },
    fast:    { msPerCell: 2,  maxMs: 1200 },
    instant: { msPerCell: 0,  maxMs: 0 }
  };

  const ALGORITHM_NAMES = {
    BFS: 'Breadth-First Search (BFS)',
    DFS: 'Depth-First Search (DFS)'
  };

  const $ = (id) => document.getElementById(id);

  const els = {
    maze: $('maze'),
    hint: $('hint'),
    status: $('status'),
    statusText: $('statusText'),
    loops: $('loopsToggle'),
    generate: $('generateBtn'),
    find: $('findBtn'),
    compare: $('compareBtn'),
    clear: $('clearBtn'),
    reset: $('resetBtn'),
    showRow: $('showRow'),
    compareNote: $('compareNote'),
    outcome: $('rOutcome'),
    algo: $('rAlgo'),
    length: $('rLength'),
    visited: $('rVisited'),
    time: $('rTime')
  };

  const state = {
    maze: null,        // { size, grid } exactly as the server sent it
    start: null,       // { row, col } or null
    end: null,         // { row, col } or null
    cells: [],         // the <div> for every cell, row by row
    busy: false,       // true while a search / animation is running
    runId: 0,          // bumped to cancel a running search or animation
    generationId: 0,   // bumped so only the newest "generate" reply is used
    lastCompare: null  // last /api/compare reply
  };

  /* ------------------------------------------------------------------ */
  /* Small helpers                                                       */
  /* ------------------------------------------------------------------ */

  function getChoice(name) {
    return document.querySelector('input[name="' + name + '"]:checked').value;
  }

  function setChoice(name, value) {
    document.querySelector('input[name="' + name + '"][value="' + value + '"]').checked = true;
  }

  function clamp(value, min, max) {
    return Math.min(max, Math.max(min, value));
  }

  function formatMs(ms) {
    return ms === 0 ? '< 0.001 ms' : ms.toFixed(3) + ' ms';
  }

  function cellAt(row, col) {
    return state.cells[row * state.maze.size + col];
  }

  function setStatus(kind, text) {
    els.status.dataset.state = kind;
    els.statusText.textContent = text;
  }

  function setBusy(isBusy) {
    state.busy = isBusy;
    els.find.disabled = isBusy;   // stops repeated clicks on Find path / Compare
    els.compare.disabled = isBusy;
    els.maze.classList.toggle('locked', isBusy);
    els.maze.setAttribute('aria-busy', String(isBusy));
    els.showRow.querySelectorAll('button').forEach((b) => { b.disabled = isBusy; });
  }

  /** Stops any running search/animation. */
  function cancelRun() {
    state.runId++;
    setBusy(false);
    if (state.maze) {
      setStatus('ready', 'Maze ready');
    }
  }

  /* ------------------------------------------------------------------ */
  /* Messages under the maze                                             */
  /* ------------------------------------------------------------------ */

  function showError(message) {
    els.hint.textContent = message;
    els.hint.classList.add('error');
  }

  function updateHint() {
    els.hint.classList.remove('error');
    let text;
    if (!state.maze) {
      text = 'Choose a size and generate a maze to begin.';
    } else if (!state.start && !state.end) {
      text = getChoice('mode') === 'start'
        ? 'Click a cell to place the start.'
        : 'Click a cell to place the end.';
    } else if (!state.start) {
      text = 'Click a cell to place the start.';
    } else if (!state.end) {
      text = 'Now click a cell to place the end.';
    } else {
      text = 'Choose BFS or DFS, then press Find path. Click the maze again to move a marker.';
    }
    els.hint.textContent = text;
  }

  /* ------------------------------------------------------------------ */
  /* Talking to the Java server                                          */
  /* ------------------------------------------------------------------ */

  async function api(path, options) {
    let response;
    try {
      response = await fetch(path, options);
    } catch (e) {
      const error = new Error('Cannot reach the Java server. Check that it is still running.');
      error.network = true;
      throw error;
    }
    let data = null;
    try {
      data = await response.json();
    } catch (e) {
      data = null;
    }
    if (!response.ok) {
      throw new Error((data && data.error) || 'The server returned an error (' + response.status + ').');
    }
    if (data === null) {
      throw new Error('The server sent a reply that could not be read.');
    }
    return data;
  }

  function postJson(path, body) {
    return api(path, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body)
    });
  }

  /* ------------------------------------------------------------------ */
  /* Generating and drawing the maze                                     */
  /* ------------------------------------------------------------------ */

  async function generateMaze() {
    cancelRun(); // a running animation must stop before the maze changes
    const myGeneration = ++state.generationId;
    const size = getChoice('size');
    setStatus('busy', 'Generating…');

    try {
      const data = await api('/api/maze?size=' + size + '&loops=' + els.loops.checked);
      if (myGeneration !== state.generationId) return; // a newer maze was requested meanwhile

      state.maze = { size: data.size, grid: data.grid };
      state.start = null;
      state.end = null;
      renderMaze();
      clearStats();
      clearCompare();
      setChoice('mode', 'start');
      setStatus('ready', 'Maze ready');
      updateHint();
    } catch (err) {
      if (myGeneration !== state.generationId) return;
      setStatus(err.network ? 'error' : (state.maze ? 'ready' : 'idle'),
                err.network ? 'Not connected' : (state.maze ? 'Maze ready' : 'No maze yet'));
      showError(err.message);
    }
  }

  /** Builds one <div> per cell. Wall bits: 1 = north, 2 = east, 4 = south, 8 = west. */
  function renderMaze() {
    const size = state.maze.size;
    const grid = state.maze.grid;

    els.maze.style.gridTemplateColumns = 'repeat(' + size + ', 1fr)';
    els.maze.style.gridTemplateRows = 'repeat(' + size + ', 1fr)';
    els.maze.classList.toggle('dense', size > 21);
    els.maze.setAttribute('aria-label', size + ' by ' + size + ' maze');

    const fragment = document.createDocumentFragment();
    state.cells = [];
    for (let r = 0; r < size; r++) {
      for (let c = 0; c < size; c++) {
        const div = document.createElement('div');
        div.className = 'cell';
        div.dataset.row = r;
        div.dataset.col = c;
        // Only north and west walls are drawn per cell (the maze border draws the rest).
        if (r > 0 && (grid[r][c] & 1)) div.classList.add('wn');
        if (c > 0 && (grid[r][c] & 8)) div.classList.add('ww');
        state.cells.push(div);
        fragment.appendChild(div);
      }
    }
    els.maze.replaceChildren(fragment);
  }

  function clearPathVisuals() {
    state.cells.forEach((div) => div.classList.remove('visited', 'path'));
  }

  /* ------------------------------------------------------------------ */
  /* Choosing the start and end cells                                    */
  /* ------------------------------------------------------------------ */

  els.maze.addEventListener('click', (event) => {
    const div = event.target.closest('.cell');
    if (div) {
      selectCell(Number(div.dataset.row), Number(div.dataset.col));
    }
  });

  function selectCell(row, col) {
    if (!state.maze) {
      showError('Generate a maze first.');
      return;
    }
    if (state.busy) {
      showError('Please wait for the search to finish, or press Clear path.');
      return;
    }

    const mode = getChoice('mode'); // 'start' or 'end'
    const other = mode === 'start' ? state.end : state.start;
    if (other && other.row === row && other.col === col) {
      showError('Start and end must be different cells.');
      return;
    }

    // Moving a marker makes old results out of date.
    clearPathVisuals();
    clearStats();
    clearCompare();

    const previous = state[mode];
    if (previous) {
      cellAt(previous.row, previous.col).classList.remove(mode);
    }
    state[mode] = { row: row, col: col };
    cellAt(row, col).classList.add(mode);

    if (mode === 'start' && !state.end) {
      setChoice('mode', 'end'); // convenient: next click places the end
    }
    updateHint();
  }

  document.querySelectorAll('input[name="mode"]').forEach((radio) => {
    radio.addEventListener('change', updateHint);
  });

  /** Returns a message if we are not ready to search yet, otherwise null. */
  function problemBeforeSearch() {
    if (!state.maze) return 'Generate a maze first.';
    if (!state.start && !state.end) return 'Click the maze to place a start and an end first.';
    if (!state.start) return 'Click a cell to place the start.';
    if (!state.end) return 'Click a cell to place the end.';
    if (state.start.row === state.end.row && state.start.col === state.end.col) {
      return 'Start and end must be different cells.';
    }
    return null;
  }

  /* ------------------------------------------------------------------ */
  /* Searching: ask Java, then animate the answer                        */
  /* ------------------------------------------------------------------ */

  /**
   * Runs one search task. Handles the "busy" state, cancellation and errors.
   * `task` receives a run id; whenever it awaits something it must check that the
   * id is still current (otherwise the user cancelled and it should stop quietly).
   */
  async function withRun(task) {
    if (state.busy) return;
    const problem = problemBeforeSearch();
    if (problem) {
      showError(problem);
      return;
    }

    const run = ++state.runId;
    setBusy(true);
    clearPathVisuals();
    clearStats();
    updateHint();
    setStatus('busy', 'Searching…');

    try {
      await task(run);
    } catch (err) {
      if (run === state.runId) {
        setStatus(err.network ? 'error' : 'ready', err.network ? 'Not connected' : 'Maze ready');
        showError(err.message);
        setBusy(false);
      }
      return;
    }
    if (run === state.runId) {
      setBusy(false);
      setStatus('ready', 'Maze ready');
    }
  }

  function requestBody(extra) {
    return Object.assign({ grid: state.maze.grid, start: state.start, end: state.end }, extra);
  }

  function findPath() {
    return withRun(async (run) => {
      const result = await postJson('/api/solve', requestBody({ algorithm: getChoice('algo') }));
      if (run !== state.runId) return;
      await playResult(result, run);
    });
  }

  function compareBoth() {
    return withRun(async (run) => {
      const data = await postJson('/api/compare', requestBody({}));
      if (run !== state.runId) return;
      state.lastCompare = data;
      showCompare(data);
      // Also draw the algorithm that is currently selected.
      await playResult(data[getChoice('algo').toLowerCase()], run);
    });
  }

  function showStoredRoute(which) {
    if (!state.lastCompare) return;
    return withRun(async (run) => {
      await playResult(state.lastCompare[which], run);
    });
  }

  /** Animates explored cells, then the route, then fills in the results. */
  async function playResult(result, run) {
    const speed = SPEEDS[getChoice('speed')];

    const exploreMs = speed.maxMs === 0
      ? 0
      : clamp(result.visited.length * speed.msPerCell, 250, speed.maxMs);
    if (!(await reveal(result.visited, 'visited', exploreMs, run))) return;

    if (result.found) {
      const routeMs = speed.maxMs === 0 ? 0 : clamp(result.path.length * 25, 300, 1500);
      if (!(await reveal(result.path, 'path', routeMs, run))) return;
    }
    showStats(result);
  }

  /**
   * Adds a CSS class to a list of cells over `durationMs`. Several cells per frame,
   * so big mazes finish in the same time as small ones. Uses requestAnimationFrame,
   * so the page never freezes. Resolves to false if the run was cancelled.
   */
  function reveal(cellList, className, durationMs, run) {
    return new Promise((resolve) => {
      if (durationMs === 0) {
        cellList.forEach((p) => cellAt(p[0], p[1]).classList.add(className));
        resolve(true);
        return;
      }
      const frames = Math.max(1, Math.round(durationMs / 16.7));
      const perFrame = Math.max(1, Math.ceil(cellList.length / frames));
      let index = 0;

      function step() {
        if (run !== state.runId) {
          resolve(false);
          return;
        }
        const stop = Math.min(index + perFrame, cellList.length);
        for (; index < stop; index++) {
          cellAt(cellList[index][0], cellList[index][1]).classList.add(className);
        }
        if (index < cellList.length) {
          requestAnimationFrame(step);
        } else {
          resolve(true);
        }
      }
      requestAnimationFrame(step);
    });
  }

  /* ------------------------------------------------------------------ */
  /* Results and comparison                                              */
  /* ------------------------------------------------------------------ */

  function showStats(result) {
    els.outcome.textContent = result.found ? 'Path found' : 'No path found';
    els.outcome.className = result.found ? 'good' : 'bad';
    els.algo.textContent = ALGORITHM_NAMES[result.algorithm];
    els.length.textContent = result.found ? result.pathLength + ' steps' : '—';
    els.visited.textContent = result.visitedCount + ' cells';
    els.time.textContent = formatMs(result.timeMs);
  }

  function clearStats() {
    els.outcome.textContent = '—';
    els.outcome.className = '';
    els.algo.textContent = '—';
    els.length.textContent = '—';
    els.visited.textContent = '—';
    els.time.textContent = '—';
  }

  const COMPARE_FORMATTERS = {
    found: (r) => (r.found ? 'Yes' : 'No'),
    pathLength: (r) => (r.found ? String(r.pathLength) : '—'),
    visitedCount: (r) => String(r.visitedCount),
    timeMs: (r) => formatMs(r.timeMs)
  };

  function fillCompareTable(data) {
    document.querySelectorAll('[data-cell]').forEach((td) => {
      const parts = td.dataset.cell.split('.'); // e.g. "bfs.pathLength"
      td.textContent = data ? COMPARE_FORMATTERS[parts[1]](data[parts[0]]) : '—';
    });
  }

  function showCompare(data) {
    fillCompareTable(data);
    const bfs = data.bfs;
    const dfs = data.dfs;
    let note;
    if (!bfs.found || !dfs.found) {
      note = 'No route exists between these two cells.';
    } else if (dfs.pathLength > bfs.pathLength) {
      note = 'BFS found the shortest route (' + bfs.pathLength + ' steps). DFS found a longer one ('
        + dfs.pathLength + ' steps), which is allowed: DFS does not promise the shortest path.';
    } else {
      note = 'Both found a ' + bfs.pathLength + '-step route this time. BFS guarantees the shortest; '
        + 'DFS only matches it when its first route happens to be shortest, or the maze has just one route.';
    }
    els.compareNote.textContent = note;
    els.showRow.hidden = false;
  }

  function clearCompare() {
    state.lastCompare = null;
    fillCompareTable(null);
    els.compareNote.textContent = '';
    els.showRow.hidden = true;
  }

  /* ------------------------------------------------------------------ */
  /* Clear / reset                                                       */
  /* ------------------------------------------------------------------ */

  function clearPath() {
    cancelRun();
    clearPathVisuals();
    clearStats();
    updateHint();
  }

  function resetMaze() {
    if (!state.maze) return;
    cancelRun();
    clearPathVisuals();
    state.cells.forEach((div) => div.classList.remove('start', 'end'));
    state.start = null;
    state.end = null;
    clearStats();
    clearCompare();
    setChoice('mode', 'start');
    updateHint();
  }

  /* ------------------------------------------------------------------ */
  /* Wiring and start-up                                                 */
  /* ------------------------------------------------------------------ */

  els.generate.addEventListener('click', generateMaze);
  els.find.addEventListener('click', findPath);
  els.compare.addEventListener('click', compareBoth);
  els.clear.addEventListener('click', clearPath);
  els.reset.addEventListener('click', resetMaze);

  els.showRow.querySelectorAll('button').forEach((button) => {
    button.addEventListener('click', () => showStoredRoute(button.dataset.show));
  });

  // Changing the size or the loops option builds a fresh maze straight away,
  // so what you see always matches what is selected.
  document.querySelectorAll('input[name="size"]').forEach((radio) => {
    radio.addEventListener('change', generateMaze);
  });
  els.loops.addEventListener('change', generateMaze);

  generateMaze(); // show a maze as soon as the page opens
})();
