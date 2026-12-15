/* MazeX Frontend Controller
 *
 * Connects the MazeX HTML/CSS arena to the Java HTTP backend:
 *   - Session authentication (signup, login, logout, /api/auth/me)
 *   - 30-level progression & manual player-controlled maze solving
 *   - Algorithm Lab animations & 5-algorithm comparison dashboard
 *   - Player progress dashboard, badges, and sound effects
 */
(() => {
  'use strict';

  const DIRS = [
    { dr: -1, dc: 0, wallBit: 1 }, // 0: North
    { dr: 0, dc: 1, wallBit: 2 },  // 1: East
    { dr: 1, dc: 0, wallBit: 4 },  // 2: South
    { dr: 0, dc: -1, wallBit: 8 }  // 3: West
  ];

  const SPEEDS = {
    relaxed: { msPerCell: 22, maxMs: 5500 },
    normal:  { msPerCell: 9,  maxMs: 2800 },
    fast:    { msPerCell: 2,  maxMs: 1100 },
    instant: { msPerCell: 0,  maxMs: 0 }
  };

  const ALGO_INFO = {
    BFS: {
      shortName: 'BFS',
      fullName: 'Breadth-First Search',
      summary: 'Explores neighbours in concentric distance layers using a FIFO queue.',
      notes: 'Always finds the shortest path in an unweighted maze, though it may visit many cells evenly around the start.',
      time: 'O(V + E)',
      space: 'O(V)'
    },
    DFS: {
      shortName: 'DFS',
      fullName: 'Depth-First Search',
      summary: 'Follows one corridor as deep as possible with a LIFO stack before backtracking.',
      notes: 'Uses little steering logic and can find a longer winding path when loops exist.',
      time: 'O(V + E)',
      space: 'O(V)'
    },
    HILL_CLIMBING: {
      shortName: 'Hill Climbing',
      fullName: 'Hill Climbing Search',
      summary: 'Greedily picks the unvisited neighbour with the smallest Manhattan distance to the goal.',
      notes: 'Never backtracks. Fast when corridors lead toward the goal, but gets stuck at dead ends or local traps.',
      time: 'O(V + E)',
      space: 'O(V)'
    },
    BIDIRECTIONAL: {
      shortName: 'Bidirectional',
      fullName: 'Bidirectional Search',
      summary: 'Runs two simultaneous BFS waves — one from Start and one from Destination — until they meet.',
      notes: 'Meets in the middle while preserving shortest-path optimality, often exploring far fewer cells than single-source BFS.',
      time: 'O(V + E)',
      space: 'O(V)'
    },
    A_STAR: {
      shortName: 'A* Search',
      fullName: 'A* Search',
      summary: 'Prioritizes cells using f(n) = g(n) + h(n), combining actual steps g(n) with Manhattan distance h(n).',
      notes: 'Because Manhattan distance never overestimates grid steps, A* guarantees the shortest path while focusing toward the goal.',
      time: 'O((V + E) log V)',
      space: 'O(V)'
    }
  };

  const BADGE_CATALOG = [
    { id: 'first_maze', title: 'First Maze Solved', desc: 'Complete Level 1 manually.' },
    { id: 'beginner_champion', title: 'Beginner Graduate', desc: 'Clear all 10 Beginner (11×11) levels.' },
    { id: 'intermediate_navigator', title: 'Junction Navigator', desc: 'Clear all 10 Intermediate (21×21) levels.' },
    { id: 'mazex_master', title: 'MazeX Master', desc: 'Complete all 30 MazeX levels.' },
    { id: 'optimal_mind', title: 'Shortest-Path Mind', desc: 'Solve any level matching the BFS shortest length.' },
    { id: 'speed_solver', title: 'Quick Thinker', desc: 'Finish a level in 15 seconds or less.' },
    { id: 'algorithm_explorer', title: 'Algorithm Explorer', desc: 'Compare all 5 algorithms in Algorithm Lab.' }
  ];

  const $ = (id) => document.getElementById(id);

  const state = {
    view: 'home',
    pendingView: null,
    user: null,
    progress: null,
    soundEnabled: true,
    audioCtx: null,
    toastTimer: null,
    tutorialDismissed: localStorage.getItem('mazex_tutorial_dismissed') === '1',

    // Gameplay state
    game: {
      level: 1,
      stage: 'Beginner',
      size: 11,
      grid: null,
      start: null,
      end: null,
      cells: [],
      player: { row: 0, col: 0 },
      path: [],         // active net trail [[r,c], ...]
      moves: 0,
      started: false,
      paused: false,
      completed: false,
      elapsedMs: 0,
      lastTick: 0,
      timerHandle: null,
      submitting: false
    },

    // Algorithm Lab state
    lab: {
      level: null,
      size: 0,
      grid: null,
      start: null,
      end: null,
      cells: [],
      selectedAlgo: 'BFS',
      resultsByAlgo: {}, // { BFS: result, ... }
      allResults: null,  // array of 5 results from /api/compare-all
      busy: false,
      runId: 0
    }
  };

  /* ------------------------------------------------------------------ */
  /* Utilities, Sound & Notifications                                   */
  /* ------------------------------------------------------------------ */

  function showToast(message, kind = 'info') {
    const el = $('toast');
    if (!el) return;
    el.textContent = message;
    el.className = 'toast ' + kind;
    el.hidden = false;
    clearTimeout(state.toastTimer);
    state.toastTimer = setTimeout(() => {
      el.hidden = true;
    }, 3200);
  }

  function playTone(freq, durationSec, type = 'sine', volume = 0.04) {
    if (!state.soundEnabled) return;
    const AudioContextClass = window.AudioContext || window.webkitAudioContext;
    if (!AudioContextClass) return;
    try {
      if (!state.audioCtx) {
        state.audioCtx = new AudioContextClass();
      }
      if (state.audioCtx.state === 'suspended') {
        state.audioCtx.resume().catch(() => {});
      }
      const osc = state.audioCtx.createOscillator();
      const gain = state.audioCtx.createGain();
      osc.type = type;
      osc.frequency.value = freq;
      gain.gain.setValueAtTime(volume, state.audioCtx.currentTime);
      gain.gain.exponentialRampToValueAtTime(0.001, state.audioCtx.currentTime + durationSec);
      osc.connect(gain);
      gain.connect(state.audioCtx.destination);
      osc.start();
      osc.stop(state.audioCtx.currentTime + durationSec);
    } catch (_) {
      // Ignore audio errors if blocked by browser autoplay rules.
    }
  }

  function soundStep() { playTone(440, 0.045, 'triangle', 0.025); }
  function soundBump() { playTone(145, 0.09, 'sawtooth', 0.03); }
  function soundWin() {
    playTone(523.25, 0.11, 'sine', 0.04);
    setTimeout(() => playTone(659.25, 0.11, 'sine', 0.04), 90);
    setTimeout(() => playTone(783.99, 0.22, 'sine', 0.045), 180);
  }

  function formatDuration(ms) {
    if (!ms || ms <= 0) return '00:00.0';
    const totalTenths = Math.floor(ms / 100);
    const tenths = totalTenths % 10;
    const totalSecs = Math.floor(totalTenths / 10);
    const secs = totalSecs % 60;
    const mins = Math.floor(totalSecs / 60);
    return String(mins).padStart(2, '0') + ':' + String(secs).padStart(2, '0') + '.' + tenths;
  }

  function formatSec(ms) {
    if (!ms || ms <= 0) return '—';
    return (ms / 1000).toFixed(1) + ' s';
  }

  function formatMs(ms) {
    if (ms === null || ms === undefined) return '—';
    const num = Number(ms);
    return num === 0 ? '< 0.001 ms' : num.toFixed(3) + ' ms';
  }

  function clamp(v, min, max) {
    return Math.min(max, Math.max(min, v));
  }

  function stageClass(stage) {
    const s = String(stage || '').toLowerCase();
    if (s.includes('inter')) return 'intermediate';
    if (s.includes('adv')) return 'advanced';
    return 'beginner';
  }

  function badgeTitle(id) {
    const found = BADGE_CATALOG.find((b) => b.id === id);
    return found ? found.title : id;
  }

  /* ------------------------------------------------------------------ */
  /* HTTP JSON API Helper                                               */
  /* ------------------------------------------------------------------ */

  async function api(path, options = {}) {
    let response;
    try {
      response = await fetch(path, Object.assign({ credentials: 'same-origin' }, options));
    } catch (_) {
      const err = new Error('Cannot reach the Java server. Ensure run.bat is running.');
      err.network = true;
      throw err;
    }
    let data = null;
    try {
      data = await response.json();
    } catch (_) {
      data = null;
    }
    if (!response.ok) {
      const err = new Error((data && data.error) || 'Server error (' + response.status + ').');
      err.status = response.status;
      if (response.status === 401 && state.user) {
        handleSessionExpired();
      }
      throw err;
    }
    if (data === null) {
      throw new Error('The server returned an unreadable response.');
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

  function handleSessionExpired() {
    state.user = null;
    state.progress = null;
    stopGameTimer();
    updateAuthUI();
    showView('auth');
    showAuthAlert('Your session expired. Please log in again.', 'error');
  }

  /* ------------------------------------------------------------------ */
  /* Navigation & View Switching                                        */
  /* ------------------------------------------------------------------ */

  const PROTECTED_VIEWS = new Set(['play', 'lab', 'progress']);

  function showView(viewName, opts = {}) {
    if (PROTECTED_VIEWS.has(viewName) && !state.user) {
      state.pendingView = viewName;
      switchAuthTab(opts.authTab || 'login');
      showAuthAlert('Please log in or sign up to access ' + viewNameLabel(viewName) + '.', 'info');
      viewName = 'auth';
    }

    if (viewName !== 'play' && state.game.started && !state.game.completed && !state.game.paused) {
      pauseGame(true);
    }

    state.view = viewName;
    document.querySelectorAll('.view').forEach((sec) => {
      sec.classList.toggle('active', sec.id === 'view-' + viewName);
    });
    document.querySelectorAll('.nav-link').forEach((btn) => {
      btn.classList.toggle('active', btn.dataset.view === viewName);
    });

    // Close mobile nav drawer
    $('navLinks').classList.remove('open');
    $('navToggle').setAttribute('aria-expanded', 'false');

    if (viewName === 'play' && state.user) {
      if (!state.game.grid || opts.forceReload) {
        const targetLvl = opts.level || (state.progress ? state.progress.currentLevel : 1);
        loadLevel(targetLvl);
      } else {
        $('playMaze').focus();
      }
    } else if (viewName === 'lab' && state.user) {
      refreshLabWorkspace(opts.fromCompletedLevel);
    } else if (viewName === 'progress' && state.user) {
      refreshProgressDashboard();
    }
  }

  function viewNameLabel(view) {
    if (view === 'play') return 'the Play Arena';
    if (view === 'lab') return 'the Algorithm Lab';
    if (view === 'progress') return 'your Progress Dashboard';
    return 'MazeX';
  }

  /* ------------------------------------------------------------------ */
  /* Authentication                                                     */
  /* ------------------------------------------------------------------ */

  function switchAuthTab(mode) {
    const isLogin = mode === 'login';
    $('tabLogin').classList.toggle('active', isLogin);
    $('tabLogin').setAttribute('aria-selected', String(isLogin));
    $('tabSignup').classList.toggle('active', !isLogin);
    $('tabSignup').setAttribute('aria-selected', String(!isLogin));
    $('loginForm').hidden = !isLogin;
    $('signupForm').hidden = isLogin;
    clearAuthAlert();
  }

  function showAuthAlert(msg, kind = 'error') {
    const alert = $('authAlert');
    alert.textContent = msg;
    alert.className = 'alert ' + (kind === 'success' ? 'success' : 'error');
    alert.hidden = false;
  }

  function clearAuthAlert() {
    const alert = $('authAlert');
    alert.hidden = true;
    alert.textContent = '';
  }

  async function handleLoginSubmit(event) {
    event.preventDefault();
    clearAuthAlert();
    const username = $('loginUsername').value.trim();
    const password = $('loginPassword').value;
    if (!username || !password) {
      showAuthAlert('Please enter both username/email and password.', 'error');
      return;
    }

    const btn = $('loginSubmitBtn');
    btn.disabled = true;
    try {
      const data = await postJson('/api/auth/login', { username, password });
      state.user = data.user;
      state.progress = data.progress;
      state.game.grid = null;
      $('loginForm').reset();
      updateAuthUI();
      showToast('Welcome back, ' + state.user.username + '!', 'success');
      const next = state.pendingView || 'play';
      state.pendingView = null;
      showView(next);
    } catch (err) {
      showAuthAlert(err.message, 'error');
    } finally {
      btn.disabled = false;
    }
  }

  async function handleSignupSubmit(event) {
    event.preventDefault();
    clearAuthAlert();
    const username = $('signupUsername').value.trim();
    const email = $('signupEmail').value.trim();
    const password = $('signupPassword').value;
    const confirmPassword = $('signupConfirm').value;

    if (!/^[A-Za-z0-9_-]{3,24}$/.test(username)) {
      showAuthAlert('Username must be 3–24 characters (letters, numbers, _ or -).', 'error');
      return;
    }
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
      showAuthAlert('Please enter a valid email address.', 'error');
      return;
    }
    if (password.length < 6) {
      showAuthAlert('Password must be at least 6 characters.', 'error');
      return;
    }
    if (password !== confirmPassword) {
      showAuthAlert('Password and confirm password do not match.', 'error');
      return;
    }

    const btn = $('signupSubmitBtn');
    btn.disabled = true;
    try {
      const data = await postJson('/api/auth/signup', {
        username,
        email,
        password,
        confirmPassword
      });
      state.user = data.user;
      state.progress = data.progress;
      state.game.grid = null;
      $('signupForm').reset();
      updateAuthUI();
      showToast('Account created! Starting at Level 1.', 'success');
      const next = state.pendingView || 'play';
      state.pendingView = null;
      showView(next);
    } catch (err) {
      showAuthAlert(err.message, 'error');
    } finally {
      btn.disabled = false;
    }
  }

  async function handleLogout() {
    try {
      await postJson('/api/auth/logout', {});
    } catch (_) {
      // Clear local state regardless
    }
    state.user = null;
    state.progress = null;
    state.game.grid = null;
    state.lab.grid = null;
    state.lab.allResults = null;
    state.lab.resultsByAlgo = {};
    stopGameTimer();
    updateAuthUI();
    showToast('Logged out successfully.', 'info');
    showView('home');
  }

  function updateAuthUI() {
    const loggedIn = Boolean(state.user && state.progress);
    $('guestActions').hidden = loggedIn;
    $('userActions').hidden = !loggedIn;
    $('homeGuestBox').hidden = loggedIn;
    $('homeUserBox').hidden = !loggedIn;

    if (loggedIn) {
      const p = state.progress;
      const initial = state.user.username.charAt(0).toUpperCase();
      $('navAvatar').textContent = initial;
      $('navUsername').textContent = state.user.username;
      $('navUserLevel').textContent = 'Lvl ' + p.currentLevel + '/30';

      const currentStage = p.currentLevel <= 10 ? 'Beginner' : (p.currentLevel <= 20 ? 'Intermediate' : 'Advanced');
      $('homeUsername').textContent = state.user.username;
      $('homeStagePill').textContent = currentStage;
      $('homeStagePill').className = 'stage-pill ' + stageClass(currentStage);
      $('homeProgressBar').style.width = p.completionPercent + '%';
      $('homeCurrentLevel').textContent = p.currentLevel;
      $('homeCompletedCount').textContent = p.completedCount;
      $('homePercent').textContent = p.completionPercent + '%';
    }
  }

  /* ------------------------------------------------------------------ */
  /* Homepage Live Preview Maze                                         */
  /* ------------------------------------------------------------------ */

  function initHeroPreview() {
    const container = $('heroPreviewMaze');
    if (!container) return;

    // Static 7x7 decorative maze grid (4-bit wall masks: 1=N,2=E,4=S,8=W)
    const previewGrid = [
      [9,  5,  3,  9,  5,  5,  3],
      [10, 11, 10, 12, 5,  3,  10],
      [12, 2,  12, 5,  3,  10, 10],
      [9,  4,  5,  3,  10, 12, 2],
      [10, 11, 9,  6,  12, 5,  2],
      [10, 10, 12, 5,  3,  9,  6],
      [14, 12, 5,  5,  6,  12, 6]
    ];
    const route = [
      [0,0],[0,1],[0,2],[1,2],[2,2],[2,3],[2,4],[3,4],[3,5],[3,6],[4,6],[5,6],[6,6]
    ];
    const cells = [];
    const frag = document.createDocumentFragment();
    for (let r = 0; r < 7; r++) {
      for (let c = 0; c < 7; c++) {
        const div = document.createElement('div');
        div.className = 'preview-cell';
        if (r > 0 && (previewGrid[r][c] & 1)) div.classList.add('wn');
        if (c > 0 && (previewGrid[r][c] & 8)) div.classList.add('ww');
        if (r === 0 && c === 0) div.classList.add('p-start');
        if (r === 6 && c === 6) div.classList.add('p-end');
        cells.push(div);
        frag.appendChild(div);
      }
    }
    container.replaceChildren(frag);

    let stepIdx = 0;
    setInterval(() => {
      cells.forEach((c) => c.classList.remove('p-player', 'p-trail'));
      for (let i = 0; i < stepIdx; i++) {
        const [tr, tc] = route[i];
        cells[tr * 7 + tc].classList.add('p-trail');
      }
      const [pr, pc] = route[stepIdx];
      cells[pr * 7 + pc].classList.add('p-player');
      stepIdx = (stepIdx + 1) % route.length;
    }, 450);
  }

  /* ------------------------------------------------------------------ */
  /* Level Selection & Gameplay                                         */
  /* ------------------------------------------------------------------ */

  function renderLevelSelector() {
    if (!state.progress) return;
    const container = $('levelStagesContainer');
    const levels = state.progress.levels || [];
    const groups = [
      { title: 'Beginner Stage · 11 × 11', cls: 'beginner', from: 1, to: 10 },
      { title: 'Intermediate Stage · 21 × 21', cls: 'intermediate', from: 11, to: 20 },
      { title: 'Advanced Stage · 31 × 31', cls: 'advanced', from: 21, to: 30 }
    ];

    const frag = document.createDocumentFragment();
    groups.forEach((g) => {
      const box = document.createElement('div');
      box.className = 'stage-group';

      const head = document.createElement('div');
      head.className = 'stage-group-head';
      const stageCompleted = levels.filter(
        (l) => l.level >= g.from && l.level <= g.to && l.completed
      ).length;
      head.innerHTML =
        '<span class="stage-pill ' + g.cls + '">' + g.title + '</span>' +
        '<span class="muted small">' + stageCompleted + ' / 10 solved</span>';
      box.appendChild(head);

      const grid = document.createElement('div');
      grid.className = 'levels-grid';
      for (let lvl = g.from; lvl <= g.to; lvl++) {
        const info = levels[lvl - 1] || { level: lvl, unlocked: lvl === 1, completed: false };
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'level-tile';
        if (info.completed) btn.classList.add('completed');
        if (lvl === state.game.level) btn.classList.add('current');
        if (!info.unlocked) {
          btn.classList.add('locked');
          btn.disabled = true;
        }

        const icon = info.completed ? '✓' : (info.unlocked ? '▶' : '🔒');
        const sub = info.completed
          ? formatSec(info.bestTimeMs) + ' · ' + info.bestMoves + 'm'
          : (info.unlocked ? 'Unlocked' : 'Locked');

        btn.innerHTML =
          '<span class="level-tile-top"><span>Lvl ' + lvl + '</span><span>' + icon + '</span></span>' +
          '<span class="level-tile-meta">' + sub + '</span>';

        if (info.unlocked) {
          btn.addEventListener('click', () => {
            $('levelSelectPanel').hidden = true;
            loadLevel(lvl);
          });
        }
        grid.appendChild(btn);
      }
      box.appendChild(grid);
      frag.appendChild(box);
    });
    container.replaceChildren(frag);
  }

  async function loadLevel(levelNumber) {
    stopGameTimer();
    $('pauseOverlay').hidden = true;
    $('winOverlay').hidden = true;
    setPlayHint('Loading Level ' + levelNumber + '...', false);

    try {
      const data = await api('/api/levels/play?level=' + levelNumber);
      const g = state.game;
      g.level = data.level;
      g.stage = data.stage;
      g.size = data.size;
      g.grid = data.grid;
      g.start = data.start;
      g.end = data.end;
      g.player = { row: data.start.row, col: data.start.col };
      g.path = [[data.start.row, data.start.col]];
      g.moves = 0;
      g.started = false;
      g.paused = false;
      g.completed = false;
      g.elapsedMs = 0;
      g.submitting = false;

      if (state.progress) {
        state.progress.currentLevel = data.level;
        updateAuthUI();
      }

      renderPlayMaze();
      updatePlayHud();
      $('playDescription').textContent = data.description;
      $('pauseBtn').textContent = 'Pause';
      $('pauseBtn').disabled = false;
      $('tutorialBanner').hidden = state.tutorialDismissed || data.level > 2;
      setPlayHint('Use Arrow keys, WASD, or click an open neighbour to reach Destination (D).', false);
      $('playMaze').focus();
    } catch (err) {
      setPlayHint(err.message, true);
      showToast(err.message, 'error');
    }
  }

  function renderPlayMaze() {
    const g = state.game;
    const el = $('playMaze');
    el.style.gridTemplateColumns = 'repeat(' + g.size + ', 1fr)';
    el.style.gridTemplateRows = 'repeat(' + g.size + ', 1fr)';
    el.classList.toggle('dense', g.size > 21);
    el.setAttribute('aria-label', 'Level ' + g.level + ', ' + g.size + ' by ' + g.size + ' maze');

    const frag = document.createDocumentFragment();
    g.cells = [];
    for (let r = 0; r < g.size; r++) {
      for (let c = 0; c < g.size; c++) {
        const div = document.createElement('div');
        div.className = 'cell';
        div.dataset.row = r;
        div.dataset.col = c;
        if (r > 0 && (g.grid[r][c] & 1)) div.classList.add('wn');
        if (c > 0 && (g.grid[r][c] & 8)) div.classList.add('ww');
        if (r === g.start.row && c === g.start.col) div.classList.add('start');
        if (r === g.end.row && c === g.end.col) div.classList.add('end');
        g.cells.push(div);
        frag.appendChild(div);
      }
    }
    el.replaceChildren(frag);
    paintPlayerState();
  }

  function playCellAt(row, col) {
    return state.game.cells[row * state.game.size + col];
  }

  function paintPlayerState() {
    const g = state.game;
    g.cells.forEach((cell) => cell.classList.remove('player', 'trail'));
    for (let i = 0; i < g.path.length - 1; i++) {
      const [tr, tc] = g.path[i];
      playCellAt(tr, tc).classList.add('trail');
    }
    const cur = playCellAt(g.player.row, g.player.col);
    if (cur) {
      cur.classList.add('player');
    }
  }

  function updatePlayHud() {
    const g = state.game;
    $('hudLevel').textContent = g.level + ' / 30';
    $('hudStage').textContent = g.stage + ' · ' + g.size + '×' + g.size;
    $('hudStage').className = 'stage-pill ' + stageClass(g.stage);
    $('hudMoves').textContent = String(g.moves);
    $('hudTrail').textContent = String(Math.max(0, g.path.length - 1));
    $('hudTimer').textContent = formatDuration(g.elapsedMs);
  }

  function setPlayHint(text, isError) {
    const el = $('playStatusText');
    el.textContent = text;
    el.classList.toggle('error', Boolean(isError));
  }

  function startGameTimer() {
    const g = state.game;
    if (g.timerHandle) return;
    g.lastTick = performance.now();
    g.timerHandle = setInterval(() => {
      if (!g.paused && !g.completed && g.started) {
        const now = performance.now();
        g.elapsedMs += (now - g.lastTick);
        g.lastTick = now;
        $('hudTimer').textContent = formatDuration(g.elapsedMs);
      } else {
        g.lastTick = performance.now();
      }
    }, 100);
  }

  function stopGameTimer() {
    if (state.game.timerHandle) {
      clearInterval(state.game.timerHandle);
      state.game.timerHandle = null;
    }
  }

  function pauseGame(forcePause) {
    const g = state.game;
    if (!g.grid || g.completed) return;
    const nextPaused = typeof forcePause === 'boolean' ? forcePause : !g.paused;
    if (nextPaused === g.paused) return;

    if (nextPaused && g.started) {
      const now = performance.now();
      g.elapsedMs += (now - g.lastTick);
      g.lastTick = now;
    } else if (!nextPaused) {
      g.lastTick = performance.now();
    }

    g.paused = nextPaused;
    $('pauseOverlay').hidden = !g.paused;
    $('pauseBtn').textContent = g.paused ? 'Resume' : 'Pause';
    if (!g.paused) {
      $('playMaze').focus();
    }
  }

  function attemptMove(dirIndex) {
    const g = state.game;
    if (!g.grid || g.paused || g.completed || g.submitting) return false;

    const dir = DIRS[dirIndex];
    if (!dir) return false;

    const r = g.player.row;
    const c = g.player.col;
    const nr = r + dir.dr;
    const nc = c + dir.dc;

    // Respect walls and grid boundaries strictly
    if ((g.grid[r][c] & dir.wallBit) !== 0 || nr < 0 || nr >= g.size || nc < 0 || nc >= g.size) {
      soundBump();
      const mazeEl = $('playMaze');
      mazeEl.classList.remove('bump');
      void mazeEl.offsetWidth;
      mazeEl.classList.add('bump');
      setPlayHint('Wall ahead! Try an open corridor.', true);
      return false;
    }

    if (!g.started) {
      g.started = true;
      startGameTimer();
    }

    g.moves++;
    g.player = { row: nr, col: nc };

    // If stepping directly back to the previous cell on the active trail, retract cleanly
    // while leaving a subtle breadcrumb so dead-end exploration stays visible.
    if (g.path.length >= 2) {
      const prev = g.path[g.path.length - 2];
      if (prev[0] === nr && prev[1] === nc) {
        const popped = g.path.pop();
        playCellAt(popped[0], popped[1]).classList.add('breadcrumb');
      } else {
        g.path.push([nr, nc]);
      }
    } else {
      g.path.push([nr, nc]);
    }

    soundStep();
    paintPlayerState();
    updatePlayHud();
    setPlayHint('Navigating Level ' + g.level + '...', false);

    if (nr === g.end.row && nc === g.end.col) {
      handleLevelReachedGoal();
    }
    return true;
  }

  function handleMazeCellClick(targetRow, targetCol) {
    const g = state.game;
    if (!g.grid || g.paused || g.completed || g.submitting) return;
    const r = g.player.row;
    const c = g.player.col;
    const dr = targetRow - r;
    const dc = targetCol - c;
    if (dr === 0 && dc === 0) return;

    // Allow 1-step click or clicking straight down an unobstructed corridor
    if (dr !== 0 && dc !== 0) {
      setPlayHint('Move horizontally or vertically along open passages.', true);
      return;
    }

    let dirIndex = -1;
    let steps = 0;
    if (dr < 0) { dirIndex = 0; steps = -dr; }
    else if (dc > 0) { dirIndex = 1; steps = dc; }
    else if (dr > 0) { dirIndex = 2; steps = dr; }
    else if (dc < 0) { dirIndex = 3; steps = -dc; }

    for (let i = 0; i < steps; i++) {
      const moved = attemptMove(dirIndex);
      if (!moved || g.completed) break;
    }
  }

  async function handleLevelReachedGoal() {
    const g = state.game;
    g.completed = true;
    g.submitting = true;
    const now = performance.now();
    if (g.started) {
      g.elapsedMs += (now - g.lastTick);
    }
    stopGameTimer();
    $('pauseBtn').disabled = true;
    updatePlayHud();
    soundWin();

    const finalTimeMs = Math.max(100, Math.round(g.elapsedMs));
    // Ensure a valid path list from Start to End without loops if player looped back on themselves;
    // any contiguous open-passage walk is accepted by LevelManager, and g.path is guaranteed contiguous.
    try {
      const res = await postJson('/api/levels/complete', {
        level: g.level,
        grid: g.grid,
        path: g.path,
        moves: g.moves,
        timeMs: finalTimeMs
      });

      state.progress = res.progress;
      updateAuthUI();

      $('winTitle').textContent = 'Level ' + res.level + ' Completed!';
      $('winTime').textContent = formatSec(res.timeMs);
      $('winMoves').textContent = String(res.moves);
      $('winPathLen').textContent = res.pathLength + ' steps';
      $('winOptimal').textContent = res.optimalLength + ' steps';

      const badgesBox = $('winBadges');
      if (res.newBadges && res.newBadges.length > 0) {
        badgesBox.innerHTML = res.newBadges
          .map((id) => '<span class="badge-chip">★ Unlocked: ' + badgeTitle(id) + '</span>')
          .join('');
        badgesBox.hidden = false;
      } else {
        badgesBox.hidden = true;
        badgesBox.innerHTML = '';
      }

      const nextBtn = $('winNextBtn');
      if (res.level < 30) {
        nextBtn.textContent = 'Next Level (Lvl ' + (res.level + 1) + ') →';
        nextBtn.dataset.action = 'next';
      } else {
        nextBtn.textContent = 'View All Progress';
        nextBtn.dataset.action = 'progress';
      }

      $('winOverlay').hidden = false;
      setPlayHint('Level ' + res.level + ' cleared! Compare your solution in Algorithm Lab or continue.', false);
      showToast('Level ' + res.level + ' completed!', 'success');
    } catch (err) {
      setPlayHint(err.message, true);
      showToast(err.message, 'error');
    } finally {
      g.submitting = false;
    }
  }

  /* ------------------------------------------------------------------ */
  /* Algorithm Lab & Comparison Dashboard                               */
  /* ------------------------------------------------------------------ */

  function getCompletedLevelsList() {
    if (!state.progress || !state.progress.levels) return [];
    return state.progress.levels.filter((l) => l.completed);
  }

  async function refreshLabWorkspace(preferredLevel) {
    const completed = getCompletedLevelsList();
    if (completed.length === 0) {
      $('labLockedNotice').hidden = false;
      $('labWorkspace').hidden = true;
      return;
    }

    $('labLockedNotice').hidden = true;
    $('labWorkspace').hidden = false;

    const select = $('labLevelSelect');
    select.innerHTML = completed
      .map((l) => '<option value="' + l.level + '">Level ' + l.level + ' · ' + l.stage + ' (' + l.size + '×' + l.size + ')</option>')
      .join('');

    let target = preferredLevel;
    if (!target || !completed.some((l) => l.level === Number(target))) {
      if (state.lab.level && completed.some((l) => l.level === state.lab.level)) {
        target = state.lab.level;
      } else {
        target = completed[completed.length - 1].level;
      }
    }
    select.value = String(target);

    await loadLabMaze(Number(target), Boolean(preferredLevel));
  }

  async function loadLabMaze(levelNum, autoCompare = false) {
    cancelLabRun();
    try {
      let grid, size, start, end;
      if (state.game.grid && state.game.level === levelNum) {
        grid = state.game.grid;
        size = state.game.size;
        start = state.game.start;
        end = state.game.end;
      } else {
        const data = await api('/api/levels/play?level=' + levelNum);
        grid = data.grid;
        size = data.size;
        start = data.start;
        end = data.end;
      }

      const lab = state.lab;
      lab.level = levelNum;
      lab.size = size;
      lab.grid = grid;
      lab.start = start;
      lab.end = end;
      lab.resultsByAlgo = {};
      lab.allResults = null;

      renderLabMaze();
      resetLabStatsAndCharts();
      updateLabGuideCard();

      if (autoCompare) {
        await runAllAlgorithms();
      }
    } catch (err) {
      showToast(err.message, 'error');
    }
  }

  function renderLabMaze() {
    const lab = state.lab;
    const el = $('labMaze');
    el.style.gridTemplateColumns = 'repeat(' + lab.size + ', 1fr)';
    el.style.gridTemplateRows = 'repeat(' + lab.size + ', 1fr)';
    el.classList.toggle('dense', lab.size > 21);

    const frag = document.createDocumentFragment();
    lab.cells = [];
    for (let r = 0; r < lab.size; r++) {
      for (let c = 0; c < lab.size; c++) {
        const div = document.createElement('div');
        div.className = 'cell';
        if (r > 0 && (lab.grid[r][c] & 1)) div.classList.add('wn');
        if (c > 0 && (lab.grid[r][c] & 8)) div.classList.add('ww');
        if (r === lab.start.row && c === lab.start.col) div.classList.add('start');
        if (r === lab.end.row && c === lab.end.col) div.classList.add('end');
        lab.cells.push(div);
        frag.appendChild(div);
      }
    }
    el.replaceChildren(frag);
  }

  function clearLabCellClasses() {
    const prefixes = ['lab-exp-', 'lab-path-'];
    state.lab.cells.forEach((cell) => {
      Array.from(cell.classList).forEach((cls) => {
        if (prefixes.some((p) => cls.startsWith(p))) {
          cell.classList.remove(cls);
        }
      });
    });
  }

  function labCellAt(r, c) {
    return state.lab.cells[r * state.lab.size + c];
  }

  function cancelLabRun() {
    state.lab.runId++;
    state.lab.busy = false;
    $('labRunAllBtn').disabled = false;
    $('labReplayBtn').disabled = false;
  }

  function updateLabGuideCard() {
    const info = ALGO_INFO[state.lab.selectedAlgo];
    if (!info) return;
    $('labGuideCard').innerHTML =
      '<h4>' + info.fullName + '</h4>' +
      '<p>' + info.summary + '</p>' +
      '<p class="muted">' + info.notes + '</p>' +
      '<div class="guide-meta">' +
      '<span>Time: <code>' + info.time + '</code></span>' +
      '<span>Space: <code>' + info.space + '</code></span>' +
      '</div>';

    // Sync legend colors to selected algorithm
    const expSwatch = $('labLegendExp');
    const pathSwatch = $('labLegendPath');
    const colorMap = {
      BFS: ['rgba(34, 211, 238, 0.35)', '#22D3EE'],
      DFS: ['rgba(139, 92, 246, 0.35)', '#A78BFA'],
      HILL_CLIMBING: ['rgba(245, 158, 11, 0.35)', '#FBBF24'],
      BIDIRECTIONAL: ['rgba(16, 185, 129, 0.35)', '#34D399'],
      A_STAR: ['rgba(236, 72, 153, 0.35)', '#F472B6']
    };
    const [expCol, pathCol] = colorMap[state.lab.selectedAlgo] || colorMap.BFS;
    expSwatch.style.background = expCol;
    expSwatch.style.borderColor = pathCol;
    pathSwatch.style.background = pathCol;
  }

  function resetLabStatsAndCharts() {
    $('labStatAlgo').textContent = '—';
    $('labStatOutcome').textContent = '—';
    $('labStatPath').textContent = '—';
    $('labStatVisited').textContent = '—';
    $('labStatExplored').textContent = '—';
    $('labStatTime').textContent = '—';
    $('labAlgoNote').textContent = 'Click "Run All 5 Algorithms" to compare all algorithms on Level ' + state.lab.level + '.';

    ['chartVisited', 'chartPath', 'chartTime'].forEach((id) => {
      $(id).innerHTML = '<p class="muted small">Waiting for comparison run...</p>';
    });
    $('labTableBody').innerHTML =
      '<tr><td colspan="8" class="muted center">Run all five algorithms to populate live comparison metrics.</td></tr>';
    $('labInterpretationText').textContent =
      'Run all five algorithms above to see a breakdown of how each algorithm behaved on this maze.';
  }

  async function runAllAlgorithms() {
    const lab = state.lab;
    if (!lab.grid || lab.busy) return;

    const runId = ++lab.runId;
    lab.busy = true;
    $('labRunAllBtn').disabled = true;
    $('labReplayBtn').disabled = true;
    clearLabCellClasses();
    $('labAlgoNote').textContent = 'Running BFS, DFS, Hill Climbing, Bidirectional Search, and A* in Java...';

    try {
      const data = await postJson('/api/compare-all', {
        grid: lab.grid,
        start: lab.start,
        end: lab.end,
        level: lab.level
      });
      if (runId !== lab.runId) return;

      lab.allResults = data.results;
      lab.resultsByAlgo = {};
      data.results.forEach((r) => {
        lab.resultsByAlgo[r.algorithm] = r;
      });
      if (data.progress) {
        state.progress = data.progress;
        updateAuthUI();
      }

      renderComparisonCharts(data.results);
      renderComparisonTable(data.results);
      renderComparisonInterpretation(data.results);

      const selected = lab.resultsByAlgo[lab.selectedAlgo] || data.results[0];
      await animateLabResult(selected, runId);
    } catch (err) {
      if (runId === lab.runId) {
        showToast(err.message, 'error');
        $('labAlgoNote').textContent = err.message;
      }
    } finally {
      if (runId === lab.runId) {
        lab.busy = false;
        $('labRunAllBtn').disabled = false;
        $('labReplayBtn').disabled = false;
      }
    }
  }

  async function playSelectedAlgorithm(algoKey) {
    const lab = state.lab;
    if (!lab.grid) return;

    cancelLabRun();
    lab.selectedAlgo = algoKey;
    document.querySelectorAll('#labAlgoButtons .algo-pill').forEach((btn) => {
      btn.classList.toggle('active', btn.dataset.algo === algoKey);
    });
    updateLabGuideCard();

    const runId = ++lab.runId;
    lab.busy = true;
    $('labRunAllBtn').disabled = true;
    $('labReplayBtn').disabled = true;
    clearLabCellClasses();

    try {
      let result = lab.resultsByAlgo[algoKey];
      if (!result) {
        result = await postJson('/api/solve', {
          grid: lab.grid,
          start: lab.start,
          end: lab.end,
          algorithm: algoKey
        });
        if (runId !== lab.runId) return;
        lab.resultsByAlgo[algoKey] = result;
      }
      await animateLabResult(result, runId);
    } catch (err) {
      if (runId === lab.runId) {
        showToast(err.message, 'error');
      }
    } finally {
      if (runId === lab.runId) {
        lab.busy = false;
        $('labRunAllBtn').disabled = false;
        $('labReplayBtn').disabled = false;
      }
    }
  }

  async function animateLabResult(result, runId) {
    if (!result) return;
    clearLabCellClasses();

    const speedKey = $('labSpeedSelect').value || 'normal';
    const speed = SPEEDS[speedKey] || SPEEDS.normal;
    const algo = result.algorithm;

    // Show Bidirectional waves in distinct teal/emerald shades if available
    if (algo === 'BIDIRECTIONAL' && result.visitedStart && result.visitedEnd &&
        (result.visitedStart.length > 0 || result.visitedEnd.length > 0)) {
      const merged = [];
      const maxLen = Math.max(result.visitedStart.length, result.visitedEnd.length);
      for (let i = 0; i < maxLen; i++) {
        if (i < result.visitedStart.length) merged.push({ pt: result.visitedStart[i], cls: 'lab-exp-BIDI_START' });
        if (i < result.visitedEnd.length) merged.push({ pt: result.visitedEnd[i], cls: 'lab-exp-BIDI_END' });
      }
      const exploreMs = speed.maxMs === 0 ? 0 : clamp(merged.length * speed.msPerCell, 220, speed.maxMs);
      if (!(await revealTagged(merged, exploreMs, runId))) return;
    } else {
      const exploreMs = speed.maxMs === 0 ? 0 : clamp(result.visited.length * speed.msPerCell, 220, speed.maxMs);
      if (!(await revealClass(result.visited, 'lab-exp-' + algo, exploreMs, runId))) return;
    }

    if (result.found && result.path.length > 0) {
      const pathMs = speed.maxMs === 0 ? 0 : clamp(result.path.length * 24, 240, 1400);
      if (!(await revealClass(result.path, 'lab-path-' + algo, pathMs, runId))) return;
    }

    $('labStatAlgo').textContent = result.algorithmName;
    $('labStatOutcome').textContent = result.found ? 'Path Found' : 'Stuck / No Path';
    $('labStatPath').textContent = result.found ? result.pathLength + ' steps' : '—';
    $('labStatVisited').textContent = result.visitedCount + ' cells';
    $('labStatExplored').textContent = result.exploredCount + ' cells';
    $('labStatTime').textContent = formatMs(result.timeMs);
    $('labAlgoNote').textContent = result.note || '';
  }

  function revealClass(cellList, className, durationMs, runId) {
    const tagged = cellList.map((pt) => ({ pt, cls: className }));
    return revealTagged(tagged, durationMs, runId);
  }

  function revealTagged(items, durationMs, runId) {
    return new Promise((resolve) => {
      if (durationMs === 0 || items.length === 0) {
        items.forEach(({ pt, cls }) => {
          const el = labCellAt(pt[0], pt[1]);
          if (el) el.classList.add(cls);
        });
        resolve(true);
        return;
      }
      const frames = Math.max(1, Math.round(durationMs / 16.7));
      const perFrame = Math.max(1, Math.ceil(items.length / frames));
      let idx = 0;

      function step() {
        if (runId !== state.lab.runId) {
          resolve(false);
          return;
        }
        const stop = Math.min(idx + perFrame, items.length);
        for (; idx < stop; idx++) {
          const { pt, cls } = items[idx];
          const el = labCellAt(pt[0], pt[1]);
          if (el) el.classList.add(cls);
        }
        if (idx < items.length) {
          requestAnimationFrame(step);
        } else {
          resolve(true);
        }
      }
      requestAnimationFrame(step);
    });
  }

  function renderComparisonCharts(results) {
    renderBarChart('chartVisited', results, (r) => r.visitedCount, (r) => String(r.visitedCount));
    renderBarChart(
      'chartPath',
      results,
      (r) => (r.found ? r.pathLength : 0),
      (r) => (r.found ? String(r.pathLength) : 'Stuck'),
      true
    );
    renderBarChart(
      'chartTime',
      results,
      (r) => Number(r.timeMs),
      (r) => Number(r.timeMs).toFixed(3) + ' ms'
    );
  }

  function renderBarChart(containerId, results, getValue, formatValue, markUnfound = false) {
    const container = $(containerId);
    const values = results.map(getValue);
    const maxVal = Math.max(0.001, ...values);

    container.innerHTML = results.map((r) => {
      const info = ALGO_INFO[r.algorithm] || { shortName: r.algorithm };
      const val = getValue(r);
      const pct = markUnfound && !r.found ? 0 : Math.max(4, Math.round((val / maxVal) * 100));
      const labelHtml = markUnfound && !r.found
        ? '<span class="bar-value bar-stuck">Stuck</span>'
        : '<span class="bar-value">' + formatValue(r) + '</span>';

      return (
        '<div class="bar-row">' +
          '<span class="bar-label" title="' + r.algorithmName + '">' + info.shortName + '</span>' +
          '<div class="bar-track"><div class="bar-fill ' + r.algorithm + '" style="width:' + pct + '%"></div></div>' +
          labelHtml +
        '</div>'
      );
    }).join('');
  }

  function renderComparisonTable(results) {
    const tbody = $('labTableBody');
    tbody.innerHTML = results.map((r) => {
      const statusHtml = r.found
        ? '<span class="status-tag good">Found</span>'
        : '<span class="status-tag stuck">Stuck (No)</span>';
      return (
        '<tr>' +
          '<td><strong>' + r.algorithmName + '</strong></td>' +
          '<td>' + statusHtml + '</td>' +
          '<td>' + (r.found ? r.pathLength + ' steps' : '—') + '</td>' +
          '<td>' + r.visitedCount + '</td>' +
          '<td>' + r.exploredCount + '</td>' +
          '<td>' + formatMs(r.timeMs) + '</td>' +
          '<td><code>' + r.timeComplexity + '</code></td>' +
          '<td><code>' + r.spaceComplexity + '</code></td>' +
        '</tr>'
      );
    }).join('');
  }

  function renderComparisonInterpretation(results) {
    const byAlgo = {};
    results.forEach((r) => { byAlgo[r.algorithm] = r; });

    const bfs = byAlgo.BFS;
    const dfs = byAlgo.DFS;
    const hill = byAlgo.HILL_CLIMBING;
    const bidi = byAlgo.BIDIRECTIONAL;
    const astar = byAlgo.A_STAR;

    const parts = [];
    if (bfs && bfs.found) {
      parts.push('BFS, Bidirectional Search, and A* all found the optimal shortest route of ' + bfs.pathLength + ' steps.');
    }
    if (astar && bfs) {
      if (astar.visitedCount < bfs.visitedCount) {
        parts.push('Guided by Manhattan distance, A* visited ' + astar.visitedCount + ' cells compared to BFS\'s ' + bfs.visitedCount + ' cells.');
      } else {
        parts.push('On this layout, A* visited ' + astar.visitedCount + ' cells while BFS visited ' + bfs.visitedCount + ' cells.');
      }
    }
    if (bidi && bfs) {
      parts.push('Bidirectional Search met in the middle after visiting ' + bidi.visitedCount + ' total cells.');
    }
    if (dfs && bfs && dfs.found) {
      if (dfs.pathLength > bfs.pathLength) {
        parts.push('DFS found a longer ' + dfs.pathLength + '-step path because it commits deeply to one branch without tracking shortest distance.');
      } else {
        parts.push('DFS happened to match the ' + dfs.pathLength + '-step length here, though it does not guarantee optimality.');
      }
    }
    if (hill) {
      if (hill.found) {
        parts.push('Hill Climbing reached the goal in ' + hill.pathLength + ' steps by greedily following decreasing Manhattan distance.');
      } else {
        parts.push('Hill Climbing got stuck after ' + hill.visitedCount + ' cells without reaching the destination — demonstrating how greedy local search fails at dead ends or local traps without backtracking.');
      }
    }

    // Compare against player's best recorded path on this level if present
    if (state.progress && state.progress.levels) {
      const rec = state.progress.levels.find((l) => l.level === state.lab.level);
      if (rec && rec.completed && bfs && bfs.found) {
        parts.push('Your best manual route on Level ' + state.lab.level + ' was ' + rec.bestPathLength + ' steps (optimal is ' + bfs.pathLength + ').');
      }
    }

    $('labInterpretationText').textContent = parts.join(' ');
  }

  /* ------------------------------------------------------------------ */
  /* Player Progress Dashboard                                          */
  /* ------------------------------------------------------------------ */

  async function refreshProgressDashboard() {
    try {
      const data = await api('/api/progress');
      state.user = data.user;
      state.progress = data.progress;
      updateAuthUI();
    } catch (err) {
      showToast(err.message, 'error');
      return;
    }

    const p = state.progress;
    $('dashUsername').textContent = p.username;
    $('dashCurrentLevel').textContent = p.currentLevel + ' / 30';
    $('dashCompleted').textContent = p.completedCount + ' / ' + p.totalLevels;
    $('dashPercent').textContent = p.completionPercent + '%';
    $('dashGamesPlayed').textContent = String(p.totalGamesPlayed);
    $('dashBestTime').textContent = formatSec(p.bestTimeMs);
    $('dashTotalMoves').textContent = String(p.totalMoves);

    const levels = p.levels || [];
    const begDone = levels.filter((l) => l.level <= 10 && l.completed).length;
    const intDone = levels.filter((l) => l.level >= 11 && l.level <= 20 && l.completed).length;
    const advDone = levels.filter((l) => l.level >= 21 && l.completed).length;

    $('dashOverallLabel').textContent = p.completedCount + '/30';
    $('dashOverallBar').style.width = p.completionPercent + '%';
    $('dashBegLabel').textContent = begDone + '/10';
    $('dashBegBar').style.width = (begDone * 10) + '%';
    $('dashIntLabel').textContent = intDone + '/10';
    $('dashIntBar').style.width = (intDone * 10) + '%';
    $('dashAdvLabel').textContent = advDone + '/10';
    $('dashAdvBar').style.width = (advDone * 10) + '%';

    const unlocked = new Set(p.badges || []);
    $('dashBadgesGrid').innerHTML = BADGE_CATALOG.map((b) => {
      const isUnlocked = unlocked.has(b.id);
      return (
        '<div class="badge-card ' + (isUnlocked ? 'unlocked' : 'locked') + '">' +
          '<strong>' + (isUnlocked ? '★ ' : '🔒 ') + b.title + '</strong>' +
          '<span>' + b.desc + '</span>' +
        '</div>'
      );
    }).join('');

    const recent = p.recentCompletions || [];
    if (recent.length === 0) {
      $('dashRecentBody').innerHTML =
        '<tr><td colspan="7" class="muted center">No levels completed yet. Jump into Play to solve Level 1!</td></tr>';
    } else {
      $('dashRecentBody').innerHTML = recent.map((r) => (
        '<tr>' +
          '<td><strong>Level ' + r.level + '</strong></td>' +
          '<td><span class="stage-pill ' + stageClass(r.stage) + '">' + r.stage + '</span></td>' +
          '<td>' + r.size + '×' + r.size + '</td>' +
          '<td>' + formatSec(r.timeMs) + '</td>' +
          '<td>' + r.moves + '</td>' +
          '<td>' + r.pathLength + ' steps</td>' +
          '<td>' + r.optimalLength + ' steps</td>' +
        '</tr>'
      )).join('');
    }
  }

  /* ------------------------------------------------------------------ */
  /* Event Listeners & Initialization                                   */
  /* ------------------------------------------------------------------ */

  function bindEvents() {
    // Navigation
    document.querySelectorAll('.nav-link').forEach((btn) => {
      btn.addEventListener('click', () => showView(btn.dataset.view));
    });
    document.querySelector('.brand').addEventListener('click', (e) => {
      e.preventDefault();
      showView('home');
    });
    $('navToggle').addEventListener('click', () => {
      const links = $('navLinks');
      const open = links.classList.toggle('open');
      $('navToggle').setAttribute('aria-expanded', String(open));
    });

    // Sound toggle
    $('soundToggle').addEventListener('click', () => {
      state.soundEnabled = !state.soundEnabled;
      $('soundToggle').setAttribute('aria-pressed', String(state.soundEnabled));
      $('soundIcon').textContent = state.soundEnabled ? '🔊' : '🔇';
    });

    // Auth triggers & forms
    $('navLoginBtn').addEventListener('click', () => showView('auth', { authTab: 'login' }));
    $('navSignupBtn').addEventListener('click', () => showView('auth', { authTab: 'signup' }));
    $('homeLoginBtn').addEventListener('click', () => showView('auth', { authTab: 'login' }));
    $('homeSignupBtn').addEventListener('click', () => showView('auth', { authTab: 'signup' }));
    $('logoutBtn').addEventListener('click', handleLogout);

    $('tabLogin').addEventListener('click', () => switchAuthTab('login'));
    $('tabSignup').addEventListener('click', () => switchAuthTab('signup'));
    $('switchToSignup').addEventListener('click', () => switchAuthTab('signup'));
    $('switchToLogin').addEventListener('click', () => switchAuthTab('login'));
    $('loginForm').addEventListener('submit', handleLoginSubmit);
    $('signupForm').addEventListener('submit', handleSignupSubmit);

    // Home CTA buttons
    $('heroPlayBtn').addEventListener('click', () => showView('play'));
    $('heroLabBtn').addEventListener('click', () => showView('lab'));

    // Play Arena controls
    $('dismissTutorialBtn').addEventListener('click', () => {
      state.tutorialDismissed = true;
      localStorage.setItem('mazex_tutorial_dismissed', '1');
      $('tutorialBanner').hidden = true;
    });
    $('pauseBtn').addEventListener('click', () => pauseGame());
    $('resumeOverlayBtn').addEventListener('click', () => pauseGame(false));
    $('restartBtn').addEventListener('click', () => loadLevel(state.game.level));
    $('openLevelSelectBtn').addEventListener('click', () => {
      renderLevelSelector();
      $('levelSelectPanel').hidden = false;
    });
    $('closeLevelSelectBtn').addEventListener('click', () => {
      $('levelSelectPanel').hidden = true;
    });

    // Win overlay actions
    $('winNextBtn').addEventListener('click', () => {
      $('winOverlay').hidden = true;
      if ($('winNextBtn').dataset.action === 'progress') {
        showView('progress');
      } else {
        loadLevel(Math.min(30, state.game.level + 1));
      }
    });
    $('winLabBtn').addEventListener('click', () => {
      $('winOverlay').hidden = true;
      showView('lab', { fromCompletedLevel: state.game.level });
    });
    $('winReplayBtn').addEventListener('click', () => {
      $('winOverlay').hidden = true;
      loadLevel(state.game.level);
    });

    // Maze clicks & D-pad
    $('playMaze').addEventListener('click', (e) => {
      const cell = e.target.closest('.cell');
      if (cell) {
        handleMazeCellClick(Number(cell.dataset.row), Number(cell.dataset.col));
      }
    });
    document.querySelectorAll('.dpad-btn').forEach((btn) => {
      btn.addEventListener('click', () => attemptMove(Number(btn.dataset.dir)));
    });

    // Keyboard gameplay movement
    window.addEventListener('keydown', (e) => {
      if (state.view !== 'play') return;
      const tag = e.target && e.target.tagName;
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;
      if (!$('levelSelectPanel').hidden) return;

      const key = e.key;
      if (key === 'ArrowUp' || key === 'w' || key === 'W') {
        e.preventDefault();
        attemptMove(0);
      } else if (key === 'ArrowRight' || key === 'd' || key === 'D') {
        e.preventDefault();
        attemptMove(1);
      } else if (key === 'ArrowDown' || key === 's' || key === 'S') {
        e.preventDefault();
        attemptMove(2);
      } else if (key === 'ArrowLeft' || key === 'a' || key === 'A') {
        e.preventDefault();
        attemptMove(3);
      } else if (key === 'r' || key === 'R') {
        e.preventDefault();
        loadLevel(state.game.level);
      } else if (key === 'p' || key === 'P') {
        e.preventDefault();
        pauseGame();
      }
    });

    // Algorithm Lab controls
    $('labGoPlayBtn').addEventListener('click', () => showView('play'));
    $('labLevelSelect').addEventListener('change', (e) => {
      loadLabMaze(Number(e.target.value), false);
    });
    $('labRunAllBtn').addEventListener('click', runAllAlgorithms);
    $('labReplayBtn').addEventListener('click', () => playSelectedAlgorithm(state.lab.selectedAlgo));
    document.querySelectorAll('#labAlgoButtons .algo-pill').forEach((btn) => {
      btn.addEventListener('click', () => playSelectedAlgorithm(btn.dataset.algo));
    });
  }

  async function init() {
    initHeroPreview();
    bindEvents();
    try {
      const me = await api('/api/auth/me');
      if (me.authenticated) {
        state.user = me.user;
        state.progress = me.progress;
      }
    } catch (_) {
      // Server may be starting or offline; user sees guest state cleanly.
    }
    updateAuthUI();
    showView('home');
  }

  init();
})();
