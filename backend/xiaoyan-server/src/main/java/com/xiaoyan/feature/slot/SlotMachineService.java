package com.xiaoyan.feature.slot;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.infra.cache.CacheStore;
import com.xiaoyan.common.BusinessException;
import com.xiaoyan.feature.slot.account.entity.LaohujiAccount;
import com.xiaoyan.feature.slot.account.mapper.LaohujiAccountMapper;
import com.xiaoyan.feature.slot.config.SlotConfig;
import com.xiaoyan.feature.slot.config.SlotConfigService;
import com.xiaoyan.feature.slot.engine.SlotEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 老虎机业务服务。
 * - 账户与积分：laohuji 表，原子加减，事务保证扣分与派彩一致；
 * - 幂等：clientId 缓存结果，重复请求直接返回，不重复扣分；
 * - 每局读取 SlotConfigService.current() 最新配置，管理员改动即时生效；
 * - 比倍本金暂存缓存，落袋/猜错后清掉。
 */
@Service
public class SlotMachineService {

    private static final Logger log = LoggerFactory.getLogger(SlotMachineService.class);

    private static final String KEY_SPIN = "slot:spin:%d:%s";
    private static final String KEY_DOUBLE = "slot:double:%d";
    private static final String KEY_RELIEF = "slot:relief:%d:%s";
    private static final long SPIN_IDEMPOTENT_TTL = TimeUnit.MINUTES.toMillis(10);
    private static final long DOUBLE_TTL = TimeUnit.HOURS.toMillis(1);
    private static final long RELIEF_TTL = TimeUnit.DAYS.toMillis(2);

    private final LaohujiAccountMapper accountMapper;
    private final SlotConfigService configService;
    private final CacheStore cache;
    private final ObjectMapper json = new ObjectMapper();
    private final Set<String> validSymbols = new HashSet<>(
            Arrays.asList("apple", "orange", "grape", "bell", "watermelon", "star", "seven", "bar"));

    public SlotMachineService(LaohujiAccountMapper accountMapper, SlotConfigService configService,
                              CacheStore cache) {
        this.accountMapper = accountMapper;
        this.configService = configService;
        this.cache = cache;
    }

    /** 比倍会话（缓存中暂存） */
    public static class DoubleSession {
        public int stake;
        public int rounds;

        public DoubleSession() {
        }

        public DoubleSession(int stake, int rounds) {
            this.stake = stake;
            this.rounds = rounds;
        }
    }

    /** 查询账户：首次进入按当前配置赠送初始积分。 */
    public Map<String, Object> account(Long userId) {
        SlotConfig cfg = configService.current();
        LaohujiAccount account = ensureAccount(userId, cfg.economy.initialPoints);
        Map<String, Object> data = new HashMap<>();
        data.put("points", account.getPoints());
        boolean relief = isReliefAvailable(userId, account.getPoints());
        data.put("reliefAvailable", relief);
        data.put("dailyReliefUsed", !relief);
        DoubleSession session = doubleSession(userId);
        data.put("doublePending", session != null && session.stake > 0);
        data.put("doubleStake", session == null ? 0 : session.stake);
        data.put("configVersion", cfg.version);
        return data;
    }

    /** 获取配置（前端每局开始前拉取）。 */
    public SlotConfig config() {
        return configService.current();
    }

    /**
     * 押注跑灯：幂等 + 扣分 + 结果生成 + 派彩。
     * 所有轮次（付费轮 + 送灯轮）的派彩合并为比倍本金，未落袋前都不加回积分。
     */
    @Transactional(rollbackFor = Exception.class)
    @SuppressWarnings("unchecked")
    public Map<String, Object> spin(Long userId, String clientId, Map<String, Integer> bets) {
        if (clientId == null || clientId.trim().isEmpty()) {
            throw new BusinessException(400, "缺少幂等键 clientId");
        }
        String idempotentKey = String.format(KEY_SPIN, userId, clientId.trim());
        String cached = cache.get(idempotentKey);
        if (cached != null) {
            try {
                return json.readValue(cached, Map.class);
            } catch (Exception ignored) {
                cache.remove(idempotentKey);
            }
        }

        // 每局读取最新配置：管理员改动后下一局立即生效
        SlotConfig cfg = configService.current();
        Map<String, Integer> cleanBets = cleanBets(bets);
        int total = 0;
        for (Integer v : cleanBets.values()) {
            total += v;
        }
        if (total < 1) {
            throw new BusinessException(400, "请先押注");
        }
        LaohujiAccount account = ensureAccount(userId, cfg.economy.initialPoints);
        if (account.getPoints() < total) {
            throw new BusinessException(400, "积分不足");
        }

        // 原子扣分：条件更新防止并发下扣分超额
        int deducted = accountMapper.update(null, new LambdaUpdateWrapper<LaohujiAccount>()
                .eq(LaohujiAccount::getId, account.getId())
                .ge(LaohujiAccount::getPoints, total)
                .setSql("points = points - " + total));
        if (deducted == 0) {
            throw new BusinessException(400, "积分不足");
        }

        SlotEngine.SpinOutcome outcome = SlotEngine.spin(cfg, cleanBets);

        // 派彩全部留在比倍本金里，落袋前不加回积分；canDouble=false 表示没有任何派彩
        if (outcome.canDouble) {
            cache.put(String.format(KEY_DOUBLE, userId),
                    encode(new DoubleSession(outcome.doubleBase, 0)), DOUBLE_TTL);
        } else {
            cache.remove(String.format(KEY_DOUBLE, userId));
        }

        LaohujiAccount after = accountMapper.selectById(account.getId());
        Map<String, Object> data = new HashMap<>();
        data.put("rounds", outcome.rounds);
        data.put("special", outcome.special);
        data.put("specialWin", outcome.specialWin);
        data.put("freeSpins", outcome.freeSpins);
        data.put("canDouble", outcome.canDouble);
        data.put("doubleBase", outcome.doubleBase);
        data.put("reward", outcome.reward);
        data.put("totalBet", total);
        data.put("points", after.getPoints());
        data.put("configVersion", cfg.version);

        try {
            cache.put(idempotentKey, json.writeValueAsString(data), SPIN_IDEMPOTENT_TTL);
        } catch (Exception e) {
            log.warn("幂等结果缓存失败", e);
        }
        return data;
    }

    /** 比倍猜大小：猜中本金翻倍可继续，猜错清零；达到上限自动落袋。 */
    public Map<String, Object> playDouble(Long userId, String guess) {
        if (!"small".equals(guess) && !"big".equals(guess)) {
            throw new BusinessException(400, "请选择大或小");
        }
        DoubleSession session = doubleSession(userId);
        if (session == null || session.stake <= 0) {
            throw new BusinessException(400, "没有可比的积分，请先跑灯");
        }
        SlotConfig cfg = configService.current();
        int number = SlotEngine.doubleNumber(cfg, guess);
        boolean win = SlotEngine.doubleWin(cfg, number, guess);
        String doubleKey = String.format(KEY_DOUBLE, userId);
        Map<String, Object> data = new HashMap<>();
        data.put("number", number);
        data.put("guess", guess);
        data.put("win", win);

        if (win) {
            int newStake = session.stake * 2;
            int newRounds = session.rounds + 1;
            boolean canContinue = newRounds < cfg.doubleRule.maxRounds;
            data.put("stake", newStake);
            data.put("nextStake", newStake);
            data.put("canDouble", canContinue);
            if (canContinue) {
                cache.put(doubleKey, encode(new DoubleSession(newStake, newRounds)), DOUBLE_TTL);
            } else {
                // 达到连猜上限已自动落袋：必须先清掉比倍会话缓存，
                // 否则下次进入页面仍会读到 doublePending=true，误以为还有本金未落袋。
                cache.remove(doubleKey);
                LaohujiAccount after = settle(userId, newStake);
                data.put("settled", newStake);
                data.put("canDouble", false);
                data.put("points", after.getPoints());
            }
        } else {
            int lost = session.stake;
            cache.remove(doubleKey);
            LaohujiAccount after = currentAccount(userId);
            data.put("stake", 0);
            data.put("nextStake", 0);
            data.put("settled", 0);
            data.put("canDouble", false);
            data.put("lost", lost);
            data.put("points", after.getPoints());
        }
        return data;
    }

    /** 收手落袋：比倍本金加回积分并清缓存。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> cashout(Long userId) {
        DoubleSession session = doubleSession(userId);
        if (session == null || session.stake <= 0) {
            throw new BusinessException(400, "没有可落袋的积分");
        }
        cache.remove(String.format(KEY_DOUBLE, userId));
        LaohujiAccount after = settle(userId, session.stake);
        Map<String, Object> data = new HashMap<>();
        data.put("settled", session.stake);
        data.put("points", after.getPoints());
        return data;
    }

    /** 每日救济金：积分不足且当日未领时发放。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> relief(Long userId) {
        SlotConfig cfg = configService.current();
        LaohujiAccount account = ensureAccount(userId, cfg.economy.initialPoints);
        if (account.getPoints() >= 1) {
            throw new BusinessException(400, "积分充足，暂不能领取救济金");
        }
        String day = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        String key = String.format(KEY_RELIEF, userId, day);
        if (cache.get(key) != null) {
            throw new BusinessException(400, "今日救济金已领取");
        }
        accountMapper.update(null, new LambdaUpdateWrapper<LaohujiAccount>()
                .eq(LaohujiAccount::getId, account.getId())
                .setSql("points = points + " + cfg.economy.reliefAmount));
        cache.put(key, "1", RELIEF_TTL);
        LaohujiAccount after = accountMapper.selectById(account.getId());
        Map<String, Object> data = new HashMap<>();
        data.put("granted", cfg.economy.reliefAmount);
        data.put("points", after.getPoints());
        return data;
    }

    /** 当前余额（动画校准用）。 */
    public Map<String, Object> balance(Long userId) {
        Map<String, Object> data = new HashMap<>();
        data.put("points", currentAccount(userId).getPoints());
        return data;
    }

    // ---------- 内部方法 ----------

    private LaohujiAccount ensureAccount(Long userId, int initialPoints) {
        LaohujiAccount account = accountMapper.selectOne(
                new LambdaQueryWrapper<LaohujiAccount>().eq(LaohujiAccount::getUserId, userId));
        if (account == null) {
            account = new LaohujiAccount();
            account.setUserId(userId);
            account.setPoints(initialPoints);
            try {
                accountMapper.insert(account);
            } catch (Exception e) {
                account = accountMapper.selectOne(
                        new LambdaQueryWrapper<LaohujiAccount>().eq(LaohujiAccount::getUserId, userId));
                if (account == null) {
                    throw e;
                }
            }
        }
        return account;
    }

    private LaohujiAccount currentAccount(Long userId) {
        SlotConfig cfg = configService.current();
        return ensureAccount(userId, cfg.economy.initialPoints);
    }

    private LaohujiAccount settle(Long userId, int amount) {
        accountMapper.update(null, new LambdaUpdateWrapper<LaohujiAccount>()
                .eq(LaohujiAccount::getUserId, userId)
                .setSql("points = points + " + amount));
        return currentAccount(userId);
    }

    private DoubleSession doubleSession(Long userId) {
        String raw = cache.get(String.format(KEY_DOUBLE, userId));
        if (raw == null) {
            return null;
        }
        try {
            return json.readValue(raw, DoubleSession.class);
        } catch (Exception e) {
            return null;
        }
    }

    private String encode(DoubleSession session) {
        try {
            return json.writeValueAsString(session);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private boolean isReliefAvailable(Long userId, int points) {
        if (points >= 1) {
            return false;
        }
        String day = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        return cache.get(String.format(KEY_RELIEF, userId, day)) == null;
    }

    /** 只保留 8 种有效符号，每门上限 9（与前端押分面板逐条一致）。 */
    private Map<String, Integer> cleanBets(Map<String, Integer> bets) {
        Map<String, Integer> clean = new HashMap<>();
        if (bets == null) {
            return clean;
        }
        for (Map.Entry<String, Integer> e : bets.entrySet()) {
            if (validSymbols.contains(e.getKey()) && e.getValue() != null && e.getValue() > 0) {
                clean.put(e.getKey(), Math.min(9, e.getValue()));
            }
        }
        return clean;
    }
}
