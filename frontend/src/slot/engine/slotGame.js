/**
 * 老虎机游戏引擎（由交互原型改造）。
 *
 * 职责：只负责「播放动画 + 交互」，所有结果由服务端决定，通过 ctx.api 获取。
 * - createSlotGame(ctx) 返回一个 { start, destroy } 控制器。
 * - ctx 注入：$（DOM 查询）、api（后端接口）、sfx（音效）、iconSVG/hubIcon（图标）、
 *   goBack（返回菜单）、openAdmin（管理员调参入口）。
 *
 * 关键：每局开始前先 ctx.api.config() 拉取最新配置（管理员改动即时生效），
 * 再用最新配置渲染灯盘/赔率，然后才调用 spin。
 */
import { iconSVG, hubIcon } from './slotIcons';
import { sfx, unlockAudio } from './slotAudio';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const rnd = (n) => Math.floor(Math.random() * n);
const fmt = (n) => (n ?? 0).toLocaleString('zh-CN');

/** 固定 8 门符号展示元数据（名称/颜色），赔率由服务端配置提供 */
const SYM_META = {
  apple: { name: '苹果', icon: 'apple' },
  orange: { name: '橘子', icon: 'orange' },
  grape: { name: '葡萄', icon: 'grape' },
  bell: { name: '铃铛', icon: 'bell' },
  watermelon: { name: '西瓜', icon: 'watermelon' },
  star: { name: '双星', icon: 'star' },
  seven: { name: '77', icon: 'seven' },
  bar: { name: 'BAR', icon: 'bar' },
};
const SYMBOL_IDS = Object.keys(SYM_META);
const SPECIAL_META = {
  grandSlam: { name: '大满贯', seal: '满', desc: '24 格全盘点亮 · 总押注 ×200' },
  nineLights: { name: '九莲宝灯', seal: '莲', desc: '九格连亮 · 总押注 ×80' },
  bigThree: { name: '大三元', seal: '三', desc: '西瓜 + 双星 + 77 同开 · 总押注 ×40' },
  bigFour: { name: '大四喜', seal: '喜', desc: '四格同符号亮 · 总押注 ×30' },
  smallThree: { name: '小三元', seal: '小', desc: '橘子 + 葡萄 + 铃铛同开 · 总押注 ×15' },
  train: { name: '开火车', seal: '车', desc: '三节车厢逐节派彩 · 每节 ×5，共 ×15' },
};

export function createSlotGame(ctx) {
  const $ = ctx.$;
  // 管理员实时判断（命中概率等内部参数仅管理员可见）
  const isAdmin = () => typeof ctx.isAdmin === 'function' && ctx.isAdmin();
  const board = $('board');
  const betPanel = $('betPanel');
  const pointsNum = $('pointsNum');
  const spinBtn = $('spinBtn');
  const totalBetEl = $('totalBet');
  const oddsLine = $('oddsLine');
  const toastEl = $('toast');
  const winPop = $('winPop');
  const hub = $('hub');

  // 运行时状态（服务端为准）
  let config = null;          // 当前配置（每局前刷新）
  let points = 0;
  let reliefAvailable = false;
  let reliefUsed = false;
  let reliefBusy = false;
  let starting = false;
  let doubleStake = 0;
  let doubleCount = 0;
  let phase = 'idle';         // idle | spinning | settling | double
  let runId = 0;              // 动画代际，用于中断
  let lastIndex = 0;
  let destroyed = false;
  let bound = false;
  let winTimer = null;        // 中奖飘字动画结束定时器，避免 class 残留导致再次进入重播
  const bets = Object.fromEntries(SYMBOL_IDS.map((id) => [id, 0]));

  function toast(msg, ms = 1700) {
    if (destroyed) return;
    toastEl.textContent = msg;
    toastEl.classList.add('show');
    clearTimeout(toast._t);
    toast._t = setTimeout(() => toastEl.classList.remove('show'), ms);
  }

  function symName(sym) {
    return sym === 'lucky' ? '幸运格' : (SYM_META[sym] ? SYM_META[sym].name : '—');
  }
  function symIconHTML(sym) {
    return sym === 'lucky' ? iconSVG('lucky') : (sym ? hubIcon(SYM_META[sym]?.icon || sym) : '');
  }
  function oddsText(id) {
    const o = config?.odds?.[id];
    if (!o) return '';
    return id === 'bar' ? `×${o.big}` : `小×${o.small} 大×${o.big}`;
  }
  function totalBet() {
    return SYMBOL_IDS.reduce((a, id) => a + bets[id], 0);
  }
  // ---------- 渲染 ----------
  function renderBoard() {
    board.querySelectorAll('.lamp').forEach((el) => el.remove());
    if (!config) return;
    const margin = 8, span = 84, step = span / 6;
    const positions = [];
    for (let i = 0; i <= 6; i++) positions.push([margin + i * step, margin]);
    for (let i = 1; i <= 6; i++) positions.push([margin + span, margin + i * step]);
    for (let i = 5; i >= 0; i--) positions.push([margin + i * step, margin + span]);
    for (let i = 5; i >= 1; i--) positions.push([margin, margin + i * step]);
    config.board.forEach((cell, i) => {
      const el = document.createElement('div');
      el.className = 'lamp' + (cell.size === 'small' ? ' small' : '') + (cell.sym === 'lucky' ? ' lucky' : '');
      el.dataset.i = i;
      el.style.left = positions[i][0] + '%';
      el.style.top = positions[i][1] + '%';
      const badge = cell.size === 'small' ? '<span class="sz">小</span>' : '';
      el.innerHTML = iconSVG(cell.sym) + badge + '<span class="dot"></span>';
      board.appendChild(el);
    });
  }
  function renderBets() {
    betPanel.innerHTML = '';
    SYMBOL_IDS.slice().reverse().forEach((id) => {
      const card = document.createElement('div');
      card.className = 'bet-card';
      card.dataset.id = id;
      card.innerHTML = `<div class="bet-head">${iconSVG(id)}<span class="nm">${SYM_META[id].name}</span></div>
        <div class="bet-odds">${oddsText(id)}</div>
        <div class="bet-num">0</div>`;
      card.addEventListener('click', () => {
        if (phase !== 'idle' && phase !== 'double') return;
        changeBet(id);
      });
      betPanel.appendChild(card);
    });
  }
  function changeBet(id) {
    const cur = bets[id], next = (cur + 1) % 10;
    if (next > cur) {
      const total = totalBet();
      if (total + 1 > points) { sfx.warn(); toast('积分不足'); return; }
    }
    bets[id] = next;
    next > cur ? sfx.betUp() : sfx.betDown();
    const numEl = betPanel.querySelector(`[data-id="${id}"] .bet-num`);
    if (numEl) { numEl.classList.remove('pop'); void numEl.offsetWidth; numEl.classList.add('pop'); }
    syncBetUI();
  }
  function syncBetUI() {
    const total = totalBet();
    SYMBOL_IDS.forEach((id) => {
      const card = betPanel.querySelector(`[data-id="${id}"]`);
      if (!card) return;
      card.querySelector('.bet-num').textContent = bets[id];
      card.classList.toggle('bet', bets[id] > 0);
    });
    totalBetEl.textContent = fmt(total);
    const canSpin = phase === 'idle' && total > 0 && total <= points;
    spinBtn.disabled = !canSpin;
    spinBtn.textContent = phase !== 'idle' ? '进 行 中 …'
      : total < 1 ? '请 先 押 分' : (total > points ? '积 分 不 足' : '跑 一 次');
    // 无押注时彻底移除（display:none），不占位也不显示「全部押分 +1」
    $('clearBtn').style.display = total > 0 && phase === 'idle' ? '' : 'none';
  }
  function syncPoints(animate) {
    pointsNum.textContent = fmt(points);
    if (animate) { pointsNum.classList.remove('bump'); void pointsNum.offsetWidth; pointsNum.classList.add('bump'); }
    const broke = points < 1 && phase === 'idle';
    const btn = $('reliefBtn');
    btn.style.display = broke ? 'inline-block' : 'none';
    btn.disabled = !reliefAvailable || reliefUsed;
    btn.textContent = reliefUsed ? '今日已领取' : `领取救济金 +${config?.economy?.reliefAmount || 500}`;
    syncBetUI();
  }
  function setHub(state, sym, odds, score) {
    $('hubState').textContent = state;
    $('hubIco').innerHTML = symIconHTML(sym);
    $('hubName').textContent = sym ? symName(sym) : '—';
    $('hubOdds').textContent = odds ? ('赔率 ×' + odds) : '';
    $('hubScore').textContent = score != null ? score : '';
  }
  function showWin(amount, label) {
    $('winBig').textContent = '+' + fmt(amount);
    $('winSmall').textContent = label || '本次获得';
    winPop.classList.remove('show'); void winPop.offsetWidth; winPop.classList.add('show');
    // v-show 隐藏再显示会让未结束的 CSS 动画重播，动画结束后务必摘掉 show
    if (winTimer) clearTimeout(winTimer);
    winTimer = setTimeout(() => { winPop.classList.remove('show'); winTimer = null; }, 1300);
  }
  function setLamps(fn) { board.querySelectorAll('.lamp').forEach(fn); }
  function lampAt(i) { return board.querySelector(`.lamp[data-i="${i}"]`); }

  /** 特殊奖点亮格（本地演出用，与服务端一致） */
  function specialCells(id) {
    if (!config) return [];
    const n = config.board.length;
    const all = config.board.map((_, i) => i);
    if (id === 'grandSlam') return all;
    const pick = (sym) => config.board.map((c, i) => c.sym === sym ? i : -1).filter((i) => i >= 0);
    const take = (arr, k) => { const a = arr.slice(), out = []; while (out.length < k && a.length) out.push(a.splice(rnd(a.length), 1)[0]); return out; };
    switch (id) {
      case 'nineLights': { const st = rnd(n); return Array.from({ length: 9 }, (_, k) => (st + k) % n); }
      case 'bigThree': return [...take(pick('watermelon'), 1), ...take(pick('star'), 1), ...take(pick('seven'), 1)];
      case 'bigFour': return take(pick(['apple', 'orange', 'grape', 'bell'][rnd(4)]), 4);
      case 'smallThree': return [...take(pick('orange'), 1), ...take(pick('grape'), 1), ...take(pick('bell'), 1)];
      case 'train': { const st = rnd(n); return [0, 1, 2].map((k) => (st + k) % n); }
      default: return [];
    }
  }
  function spName(id) { return SPECIAL_META[id]?.name || id || '特殊奖'; }

  // 每格命中权重与概率：与服务端 SlotEngine 的按权重抽格规则一致
  function cellWeight(cell) {
    const w = Number(cell?.hitWeight ?? 100);
    return Number.isFinite(w) && w > 0 ? w : 0;
  }
  function hitWeightTotal() {
    return (config?.board || []).reduce((sum, cell) => sum + cellWeight(cell), 0);
  }

  function buildRules() {
    const oddsRows = SYMBOL_IDS.map((id) => `<tr><td>${SYM_META[id].name}</td><td>${oddsText(id)}</td></tr>`).join('');
    const awardRows = [
      ...Object.values(SPECIAL_META).map((a) => `<tr><td>${a.name}</td><td>${a.desc.replace(' · ', '／')}</td></tr>`),
      '<tr><td>被吃掉</td><td>本轮无奖 · 与其他结果按权重抽取</td></tr>',
    ].join('');
    // 幸运格 7 个结果（6 特殊奖 + 被吃掉）按权重归一，概率仅管理员可见
    const specials = config?.specials || [];
    const spTotalW = specials.reduce((s, sp) => s + Math.max(0, Number(sp.weight) || 0), 0);
    const spRows = specials.map((sp) => {
      const w = Math.max(0, Number(sp.weight) || 0);
      const pct = spTotalW > 0 ? (w / spTotalW * 100).toFixed(2) : '0.00';
      const name = sp.id === 'eaten' ? '被吃掉' : (sp.name || spName(sp.id));
      const reward = sp.id === 'eaten' ? '无奖' : ('×' + (sp.mult || 0));
      return `<tr><td>${name}</td><td>${reward}</td><td>${pct}%</td></tr>`;
    }).join('');
    const spProbTable = isAdmin()
      ? `<table class="rule-tbl sp-prob-tbl"><tr><th>幸运格结果</th><th>奖励</th><th>概率</th></tr>${spRows}</table>`
      : '';
    const totalW = hitWeightTotal();
    const probRowList = (config?.board || []).map((cell, i) => {
      const name = cell.sym === 'lucky' ? '幸运' : symName(cell.sym);
      const kind = cell.sym === 'lucky' ? '' : (cell.size === 'small' ? '小' : '大');
      const pct = totalW > 0 ? (cellWeight(cell) / totalW * 100).toFixed(2) : '0.00';
      return `<tr><td>${i + 1}</td><td>${name}${kind}</td><td>${pct}%</td></tr>`;
    });
    const half = Math.ceil(probRowList.length / 2);
    const probTable = (rows) => `<table class="rule-tbl prob-tbl"><tr><th>格</th><th>符号</th><th>概率</th></tr>${rows}</table>`;
    const probSection = isAdmin() ? `
      <div class="rule-h">六、灯盘各格命中概率</div>
      24 格沿正方形边框从<span>左上角顺时针</span>编号 1~24，下表为当前生效命中概率（按各格权重归一）。管理员可在「调参」中拖动换位、改大小、调权重，概率随配置变化。
      <div class="prob-grid">${probTable(probRowList.slice(0, half).join(''))}${probTable(probRowList.slice(half).join(''))}</div>
      <p style="margin-top:8px;color:var(--accent)">比倍猜中概率：<b>${Math.round((config?.doubleRule?.winP ?? 0.5) * 100)}%</b>（服务端按此概率在区间内出数字，判定与数字同源）</p>` : '';
    $('rulesBody').innerHTML = `
      <div class="rule-h">一、基本玩法</div>
      8 门符号整张卡片即押分按钮：点一次 +1，到 9 后再点回到 0 循环。总押注不超过当前积分即可。点「跑一次」后一次性扣除总押注，灯盘沿正方形边框绕圈跑动并停在一格；仅停格符号所在门派彩。每种水果分<b>大 / 小</b>两种格位，大水果赔率高、小水果赔率低。
      <table class="rule-tbl"><tr><th>符号</th><th>赔率（小 / 大）</th></tr>${oddsRows}</table>
      <div class="rule-h">二、幸运格与特殊奖</div>
      灯盘<b>左右两边正中间各有一个「幸运格」</b>。停到幸运格时，服务端把 6 种特殊奖和<b>「被吃掉」</b>放在同一个池子里按权重抽取一个结果，互斥最多中一个；抽到「被吃掉」则本轮无奖。特殊奖按本轮总押注计算。
      <table class="rule-tbl">${awardRows}</table>
      ${spProbTable}
      <div class="rule-h">三、送灯</div>
      每次跑灯结束后按概率送 1~3 次免费跑灯，保留原押注、不再扣分；送灯轮直接进入派彩，不参与比倍。
      <div class="rule-h">四、比倍猜大小</div>
      主动押注轮产生派彩后可比倍：服务端出 1~12，猜小(1-6)/猜大(7-12)，猜中本金 ×2，最多连猜 ${config?.doubleRule?.maxRounds || 5} 次，可随时收手落袋；猜错本金清零。
      <div class="rule-h">五、积分</div>
      初始 ${config?.economy?.initialPoints ?? 20} 分；积分不足时每日可领一次救济金 ${config?.economy?.reliefAmount ?? 500} 分，也可在「积分兑换」页兑换。${probSection}`;
  }

  // ---------- 动画（原型原样保留） ----------
  async function animateRun(stopIndex, token, fast = false) {
    let cur = lastIndex;
    setLamps((l) => l.classList.remove('on', 'stop', 'special'));
    hub.classList.add('spinning');
    const laps = fast ? 1 : 2;
    const steps = laps * 24 + ((stopIndex - cur + 24) % 24);
    for (let k = 1; k <= steps; k++) {
      if (token !== runId || destroyed) return false;
      cur = (cur + 1) % 24;
      setLamps((l) => l.classList.remove('on'));
      lampAt(cur)?.classList.add('on');
      const prog = k / steps;
      const dur = (fast ? 26 : 44) + Math.pow(prog, 2.6) * (fast ? 90 : 170);
      sfx.tick(k, steps);
      setHub('跑 灯 中 …', config.board[cur]?.sym, null, '第 ' + k + ' 格');
      await sleep(dur);
    }
    if (token !== runId || destroyed) return false;
    hub.classList.remove('spinning');
    setLamps((l) => l.classList.remove('on'));
    lampAt(stopIndex)?.classList.add('stop');
    lastIndex = stopIndex;
    sfx.stop();
    setHub('停 格', config.board[stopIndex]?.sym, null, '');
    await sleep(fast ? 220 : 340);
    return token === runId;
  }

  /** 命中特殊格的第一段：全盘闪烁 + 滴滴滴预警，约 2 秒，再出结果 */
  async function flashSpecial(cells, token) {
    if (token !== runId || destroyed) return;
    hub.classList.add('spinning');
    setLamps((l) => l.classList.add('flash'));
    sfx.beep();
    await sleep(2000);
    if (token !== runId || destroyed) return;
    setLamps((l) => l.classList.remove('flash'));
    hub.classList.remove('spinning');
  }

  async function playSpecial(special, cells, win, token) {
    if (!special || token !== runId || destroyed) return;
    const a = SPECIAL_META[special] || { name: spName(special), seal: '奖', desc: '' };

    // 先播报「是啥」，再开始结算演出
    sfx.announce(a.name);
    await sleep(560);
    if (token !== runId || destroyed) return;
    hub.classList.add('spinning');
    for (const idx of cells) {
      if (token !== runId || destroyed) return;
      lampAt(idx)?.classList.add('special');
      if (special === 'grandSlam') sfx.slamStep(cells.indexOf(idx)); // 大满贯挨个命中高音
      else sfx.roll();
      await sleep(special === 'grandSlam' ? 95 : 85);
    }
    hub.classList.remove('spinning');
    if (special === 'train') sfx.trainHorn(); // 开火车：火车鸣笛 + 车轮声
    sfx.special(special);
    $('awardBox').innerHTML = `<div class="award-banner ${special === 'grandSlam' ? 'grand' : ''}">
      <div class="award-seal">${a.seal}</div>
      <div class="award-name">${a.name}</div>
      <div class="award-desc">${a.desc}</div>
      <div class="award-win">+ ${fmt(win)} 分</div>
    </div>`;
    $('awardOverlay').classList.add('show');
    await sleep(1500);
    if (token !== runId || destroyed) return;
    $('awardOverlay').classList.remove('show');
    setLamps((l) => l.classList.remove('special'));
    if (special === 'train') {
      for (let i = 1; i <= 3; i++) {
        if (token !== runId || destroyed) return;
        toast(`第 ${i} 节车厢 +${fmt(Math.round(win / 3))}`);
        sfx.trainCar(i);
        await sleep(420);
      }
    }
    setLamps((l) => l.classList.remove('stop'));
  }

  // ---------- 核心：spin（服务端权威） ----------
  async function doSpin() {
    unlockAudio(); // 必须在用户点击的同步栈内解锁，await 之后移动端浏览器不再允许
    if (phase !== 'idle') return;
    const total = totalBet();
    if (total < 1 || total > points) { sfx.warn(); toast('请先押分'); return; }
    // 立即锁住状态并禁用按钮，避免拉取配置/请求期间连点造成重复扣分
    phase = 'preparing'; syncBetUI();

    // 每局开始前：先拉最新配置（管理员改动即时生效），必要时重建灯盘
    try {
      const fresh = await ctx.api.config();
      if (fresh.version !== config?.version) {
        config = fresh;
        renderBoard();
        renderBets();
        buildRules();
      } else {
        config = fresh;
      }
    } catch (e) {
      phase = 'idle'; syncBetUI();
      toast('配置获取失败，请检查网络'); sfx.warn(); return;
    }

    unlockAudio(); sfx.click(); sfx.rollStart();
    const token = ++runId;
    phase = 'spinning';
    const betMap = { ...bets };
    points -= total; syncPoints(true);
    setLamps((l) => l.classList.remove('stop', 'special', 'on'));
    spinBtn.disabled = true;

    // 一次请求拿到所有轮次结果（付费轮 + 送灯轮），停格/赔率/特殊奖都由服务端定
    let result;
    try {
      result = await ctx.api.spin(crypto.randomUUID?.() || `${Date.now()}-${Math.random()}`, betMap);
    } catch (e) {
      phase = 'idle'; points += total; syncPoints(true);
      toast(e?.message || '跑灯失败，请重试'); sfx.warn(); return;
    }
    if (token !== runId || destroyed) return;

    const rounds = result.rounds || [];
    let totalWon = 0;
    const canDouble = !!result.canDouble;
    let doubleBase = result.doubleBase || 0;
    // 当前中奖人声歌词的播放 Promise；进入送灯轮前先等它播完，避免随机歌词被下一轮覆盖
    let songWait = Promise.resolve();

    for (let i = 0; i < rounds.length; i++) {
      if (token !== runId || destroyed) return;
      const r = rounds[i];
      const isFree = i > 0;
      if (isFree) {
        // 上一轮押中的人声歌词先播完，再开始送灯，避免随机歌词被下一轮语音覆盖
        await songWait;
        if (token !== runId || destroyed) return;
        songWait = Promise.resolve();
        sfx.free(); toast(`送灯 ${i}/${rounds.length - 1} · 保留押注免费再跑`, 2100);
        await sleep(650);
      }
      const ok = await animateRun(r.stopIndex, token, isFree);
      if (!ok) return;

      const cell = config.board[r.stopIndex] || { sym: r.stopSymbol, size: r.size };
      const luckyEat = cell.sym === 'lucky' && !r.special;
      const spId = r.special || result.special;
      const hitSpecial = !!(r.special || (i === 0 && result.special));

      // 命中幸运格（触发特殊奖或被吃掉）：先闪烁 + 滴滴滴约 2 秒再出结果
      if (cell.sym === 'lucky') {
        await flashSpecial(hitSpecial ? specialCells(spId) : [r.stopIndex], token);
        if (token !== runId || destroyed) return;
      }

      if (hitSpecial) {
        await playSpecial(spId, specialCells(spId), r.specialWin || result.specialWin || 0, token);
      } else if (luckyEat) {
        sfx.eaten(); // 柔和语音 + 木琴下行
        lampAt(r.stopIndex)?.classList.add('lucky');
        toast(isFree ? '送灯 · 幸运格被吃掉' : '幸运格 · 特殊奖被吃掉了', 1800);
        await sleep(900);
      } else if (r.baseWin > 0) {
        songWait = sfx.fruitWin() || Promise.resolve(); // 押中大小水果：随机一句人声歌词
      }

      if (token !== runId || destroyed) return;
      totalWon += r.roundWin;
      // 付费轮派彩留作比倍本金；送灯轮直接入账
      if (!isFree) {
        const cellName = symName(r.stopSymbol) + (r.stopSymbol === 'lucky' ? '' : (r.size === 'small' ? '（小）' : '（大）'));
        const label = spId ? spName(spId) : (luckyEat ? '幸运格被吃掉' : (r.baseWin > 0 ? '基础派彩' : '本次未中'));
        if (r.roundWin > 0) showWin(r.roundWin, label);
        $('hubOdds').textContent = r.stopSymbol === 'lucky' ? '幸运格' : ('赔率 ×' + (r.odds ?? 0));
        $('hubScore').textContent = '本次 +' + fmt(r.roundWin);
        oddsLine.innerHTML = r.stopSymbol === 'lucky'
          ? `本轮：<b>幸运格</b> <span class="sep">·</span> ${spId ? '触发 ' + spName(spId) : '特殊奖被吃掉'} <span class="sep">·</span> 本次获得 <b>+${fmt(r.roundWin)}</b>`
          : `本轮：<b>${cellName} ×${r.odds}</b> <span class="sep">·</span> 本次获得 <b>+${fmt(r.roundWin)}</b>`;
      } else {
        // 触发比倍时，送灯轮派彩与付费轮一起留作本金，不提前计入积分
        if (!canDouble) { points += r.roundWin; syncPoints(true); }
        if (r.roundWin > 0) showWin(r.roundWin, canDouble ? '送灯派彩 · 待落袋' : '送灯派彩');
        $('hubScore').textContent = '送灯 +' + fmt(r.roundWin) + (canDouble ? '（待落袋）' : '');
      }
      await sleep(isFree ? 420 : 500);
    }

    // 以服务端返回的最新积分校准
    if (result.points != null) { points = result.points; syncPoints(true); }
    phase = 'idle'; syncBetUI();
    if (token !== runId || destroyed) return;
    if (canDouble && doubleBase > 0) {
      openDouble(doubleBase);
      toast(`本金 ${fmt(doubleBase)} 分（含送灯收益），比倍后可落袋`, 2400);
    } else {
      toast(totalWon > 0 ? `本轮合计 +${fmt(totalWon)} 分` : '本轮未中奖，再试一次');
    }
  }

  // ---------- 比倍（服务端权威） ----------
  function openDouble(stake) {
    phase = 'double'; doubleStake = stake; doubleCount = 0;
    syncBetUI();
    $('doubleStake').textContent = fmt(doubleStake);
    $('dice').textContent = '?'; $('dice').classList.remove('rolling');
    $('diceHint').textContent = `猜小 = 1~${config?.doubleRule?.smallMax || 6}　猜大 = ${config?.doubleRule?.bigMin || 7}~${config?.doubleRule?.bigMax || 12}`;
    $('doubleResult').textContent = ''; $('doubleResult').className = 'double-result';
    $('doubleOverlay').classList.add('show');
    setDoubleBtns(false);
    sfx.free();
  }
  function setDoubleBtns(disabled) {
    ['guessSmall', 'guessBig', 'cashoutBtn'].forEach((id) => { $(id).disabled = disabled; });
    $('doubleSkipTop').disabled = disabled;
    $('doubleNote').textContent = disabled ? '揭晓中…'
      : `已连猜 ${doubleCount} / ${config?.doubleRule?.maxRounds || 5} 次 · 收手可将 ${fmt(doubleStake)} 分落袋`;
  }
  async function playDouble(guess) {
    if (phase !== 'double') return;
    unlockAudio(); sfx.click();
    phase = 'settling'; setDoubleBtns(true);
    const token = runId;
    $('dice').classList.add('rolling');
    const rollMax = config?.doubleRule?.bigMax || 12;
    for (let i = 0; i < 10; i++) {
      if (token !== runId || destroyed) return;
      $('dice').textContent = 1 + rnd(rollMax); sfx.roll(); await sleep(55);
    }
    $('dice').classList.remove('rolling');

    let res;
    try {
      res = await ctx.api.double(guess);
    } catch (e) {
      phase = 'double'; setDoubleBtns(false);
      toast(e?.message || '比倍失败，请重试'); sfx.warn(); return;
    }
    if (token !== runId || destroyed) return;

    const number = res.number;
    $('dice').textContent = number;
    sfx.reveal();
    const resultEl = $('doubleResult');
    if (res.win) {
      doubleStake = res.stake; doubleCount++;
      resultEl.textContent = `猜中了！本金翻倍 → ${fmt(doubleStake)}`;
      resultEl.className = 'double-result win';
      sfx.doubleWin();
      $('doubleStake').textContent = fmt(doubleStake);
      await sleep(950);
      if (res.canDouble === false) {
        toast('已达连猜上限，自动落袋');
        // points 已由服务端结算后返回，finishDouble 内部不再本地叠加
        finishDouble(res.settled || doubleStake, '连猜上限 · 自动落袋', res.points);
        return;
      }
      phase = 'double'; setDoubleBtns(false);
    } else {
      resultEl.textContent = `猜错了（${number}），本金清零`;
      resultEl.className = 'double-result lose';
      sfx.doubleLose();
      await sleep(1100);
      if (res.points != null) points = res.points;
      $('doubleOverlay').classList.remove('show');
      doubleStake = 0; phase = 'idle'; syncPoints(true);
      toast('比倍结束，本金未落袋');
    }
  }
  function finishDouble(amount, label, serverPoints) {
    // 服务端 settle() 已把本金加回积分并返回最新值；这里若再 points += amount 会重复计分。
    // 只有服务端没返回 points（老接口兜底）时才本地累加。
    if (serverPoints != null) points = serverPoints;
    else points += amount;
    doubleStake = 0;
    syncPoints(true); sfx.relief();
    $('doubleOverlay').classList.remove('show');
    phase = 'idle'; syncBetUI();
    showWin(amount, label);
    toast('已落袋 +' + fmt(amount) + ' 分');
  }
  async function cashout() {
    if (phase !== 'double' || doubleStake <= 0) return;
    phase = 'settling'; setDoubleBtns(true);
    const token = runId;
    let res;
    try {
      res = await ctx.api.cashout();
    } catch (e) {
      phase = 'double'; setDoubleBtns(false);
      toast(e?.message || '落袋失败，请重试'); return;
    }
    if (token !== runId || destroyed) return;
    finishDouble(res.settled, '收手落袋', res.points);
  }
  function skipDouble() { if (doubleStake > 0) void cashout(); }

  // ---------- 救济金（服务端权威） ----------
  async function claimRelief() {
    if (reliefBusy || !reliefAvailable || reliefUsed || points >= 1) return;
    reliefBusy = true;
    try {
      const res = await ctx.api.relief();
      points = res.points; reliefUsed = true; reliefAvailable = false;
      sfx.relief(); syncPoints(true);
      showWin(res.granted, '救济金');
      toast('已领取救济金 ' + fmt(res.granted) + ' 分');
    } catch (e) { toast(e?.message || '领取失败'); }
    finally { reliefBusy = false; }
  }

  // ---------- 事件绑定 ----------
  function bind() {
    // 移动端：任何用户手势的同步栈里都先解锁音频（捕获阶段，早于各按钮的 click）
    // iOS Safari / 微信 WebView 只在用户手势内允许 resume()，await 之后再调用会静音
    const unlockOnGesture = () => unlockAudio();
    (ctx.root || document).addEventListener('pointerdown', unlockOnGesture, true);
    (ctx.root || document).addEventListener('touchstart', unlockOnGesture, true);

    spinBtn.addEventListener('click', doSpin);
    $('clearBtn').addEventListener('click', () => {
      if (phase !== 'idle') return;
      let added = 0;
      SYMBOL_IDS.forEach((id) => {
        if (totalBet() >= points) return;
        bets[id] = (bets[id] + 1) % 10; added++;
      });
      if (added) sfx.betUp(); else sfx.warn();
      syncBetUI();
    });
    $('rulesBtn').addEventListener('click', () => { sfx.click(); $('rulesOverlay').classList.add('show'); });
    // 积分兑换 / 排行榜入口：从功能菜单移到老虎机页右上角
    $('pointsBtn').addEventListener('click', () => { sfx.click(); ctx.openPoints?.(); });
    $('rankBtn').addEventListener('click', () => { sfx.click(); ctx.openLeaderboard?.(); });
    // 「调参」仅管理员可见（由页面按角色渲染）；点击直接进入参数配置页
    const debugBtn = $('debugBtn');
    if (debugBtn) {
      debugBtn.addEventListener('click', () => { sfx.click(); ctx.openAdmin?.(); });
    }
    (ctx.root?.querySelectorAll('[data-close]') || document.querySelectorAll('.slot-page [data-close]')).forEach((b) =>
      b.addEventListener('click', () => { sfx.click(); $(b.dataset.close).classList.remove('show'); }));
    ['rulesOverlay'].forEach((id) => $(id).addEventListener('click', (e) => { if (e.target === $(id)) $(id).classList.remove('show'); }));
    $('reliefBtn').addEventListener('click', claimRelief);
    // 智能体托管入口：仅在按钮存在时绑定，引擎仍只创建一次、事件只绑一次
    const agentBtn = $('agentBtn');
    if (agentBtn) {
      agentBtn.addEventListener('click', () => { sfx.click(); ctx.openAgent?.(); });
    }
    $('guessSmall').addEventListener('click', () => playDouble('small'));
    $('guessBig').addEventListener('click', () => playDouble('big'));
    $('cashoutBtn').addEventListener('click', () => { sfx.click(); void cashout(); });
    $('doubleSkipTop').addEventListener('click', () => { sfx.click(); skipDouble(); });
    $('backBtn').addEventListener('click', () => {
      if (phase === 'spinning' || phase === 'settling' || phase === 'double' || doubleStake > 0) {
        $('confirmText').textContent = '动画或比倍尚未结束，确定放弃本次结果吗？';
        $('confirmOverlay').classList.add('show');
      } else {
        ctx.goBack();
      }
    });
    $('confirmNo').addEventListener('click', () => $('confirmOverlay').classList.remove('show'));
    $('confirmYes').addEventListener('click', () => {
      $('confirmOverlay').classList.remove('show');
      runId++; phase = 'idle'; doubleStake = 0;
      $('doubleOverlay').classList.remove('show'); $('awardOverlay').classList.remove('show');
      setLamps((l) => l.classList.remove('on', 'stop', 'special'));
      syncBetUI(); toast('已放弃本次结果');
    });
  }

  async function start() {
    // 页面每次进入都会刷新数据，但事件只绑定一次，避免重复触发押分/跑灯
    if (!bound) {
      bind();
      bound = true;
    }
    if (starting) return;
    starting = true;

    // 每次进入都按「全新一局」处理：清掉上次遗留的演出与弹窗。
    // 页面是 v-show 常驻挂载，残留的 .show 会让 CSS 动画在再次显示时重播
    // （典型现象：一进来就播上一次的「收手落袋」飘字）。
    runId++;
    phase = 'idle';
    doubleStake = 0;
    doubleCount = 0;
    if (winTimer) { clearTimeout(winTimer); winTimer = null; }
    winPop.classList.remove('show');
    ['doubleOverlay', 'awardOverlay', 'confirmOverlay'].forEach((id) => $(id).classList.remove('show'));
    setLamps((l) => l.classList.remove('on', 'stop', 'special', 'flash'));

    try {
      // 配置与账户并行拉取，缩短进入页面的等待
      const [fresh, acc] = await Promise.all([ctx.api.config(), ctx.api.account()]);
      config = fresh;
      points = acc.points;
      reliefAvailable = !!acc.reliefAvailable;
      reliefUsed = !!acc.dailyReliefUsed;
      if (acc.doublePending && acc.doubleStake > 0) {
        // 真正未落袋的比倍会话才恢复，并直接打开比倍弹窗让用户继续/收手
        openDouble(acc.doubleStake);
        toast(`有 ${fmt(doubleStake)} 分未落袋`, 2400);
      }
      renderBoard(); renderBets(); buildRules();
      setHub('准 备 中', null, null, '');
      syncPoints(false);
      syncBetUI(); // 进入页面即按当前押注刷新按钮状态，避免残留的「全部押分 +1」显示
    } catch (e) {
      toast('加载账户失败，请检查网络');
    } finally {
      starting = false;
    }
  }

  function destroy() {
    destroyed = true;
    runId++;
    if (winTimer) { clearTimeout(winTimer); winTimer = null; }
  }

  return { start, destroy };
}
