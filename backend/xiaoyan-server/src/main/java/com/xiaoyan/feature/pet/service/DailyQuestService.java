package com.xiaoyan.feature.pet.service;

import com.xiaoyan.feature.pet.entity.PetDailyQuest;
import com.xiaoyan.feature.pet.mapper.PetWritableMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 系统每日任务：每天自动派发、行动推进进度、完成自动发奖。 */
@Service
public class DailyQuestService {

    private static final Template[] TEMPLATES = {
            new Template("train3", "历练 3 次", 3, 60, 20, "train"),
            new Template("battle2", "战斗 2 场", 2, 80, 30, "battle"),
            new Template("win1", "赢下 1 场", 1, 100, 40, "win"),
            new Template("dungeon1", "完成 1 次副本", 1, 80, 30, "dungeon"),
            new Template("rest1", "休息 1 次", 1, 30, 10, "rest")
    };

    private final PetWritableMapper.DailyQuests quests;

    public DailyQuestService(PetWritableMapper.DailyQuests quests) {
        this.quests = quests;
    }

    /** 今日任务列表，首次查询时自动派发。 */
    public List<Map<String, Object>> today(Long petId) {
        List<PetDailyQuest> rows = ensureToday(petId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PetDailyQuest q : rows) out.add(toMap(q));
        return out;
    }

    /** 推进某类行动的进度，返回本次刚好完成的任务（由调用方发奖）。 */
    public List<PetDailyQuest> onAction(Long petId, String action) {
        List<PetDailyQuest> done = new ArrayList<>();
        for (PetDailyQuest q : ensureToday(petId)) {
            if (!"RUNNING".equals(q.getStatus())) continue;
            boolean matched = false;
            for (Template t : TEMPLATES) {
                if (t.code.equals(q.getQuestCode()) && t.action.equals(action)) {
                    matched = true;
                    break;
                }
            }
            if (!matched) continue;
            q.setProgress((q.getProgress() == null ? 0 : q.getProgress()) + 1);
            if (q.getProgress() >= q.getTarget()) {
                q.setStatus("DONE");
                done.add(q);
            }
            quests.updateById(q);
        }
        return done;
    }

    private List<PetDailyQuest> ensureToday(Long petId) {
        String date = LocalDate.now().toString();
        List<PetDailyQuest> rows = quests.ofDate(petId, date);
        if (rows.size() >= TEMPLATES.length) return rows;
        for (Template t : TEMPLATES) {
            boolean exists = false;
            for (PetDailyQuest q : rows) {
                if (t.code.equals(q.getQuestCode())) {
                    exists = true;
                    break;
                }
            }
            if (exists) continue;
            PetDailyQuest q = new PetDailyQuest();
            q.setPetId(petId);
            q.setQuestDate(date);
            q.setQuestCode(t.code);
            q.setTitle(t.title);
            q.setTarget(t.target);
            q.setProgress(0);
            q.setRewardExp(t.rewardExp);
            q.setRewardPoints(t.rewardPoints);
            q.setStatus("RUNNING");
            try {
                quests.insert(q); // 唯一索引兜底并发重复派发
                rows.add(q);
            } catch (Exception ignored) {
                rows = quests.ofDate(petId, date);
            }
        }
        return rows;
    }

    private static Map<String, Object> toMap(PetDailyQuest q) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", q.getQuestCode());
        m.put("title", q.getTitle());
        m.put("target", q.getTarget());
        m.put("progress", q.getProgress());
        m.put("rewardExp", q.getRewardExp());
        m.put("rewardPoints", q.getRewardPoints());
        m.put("status", q.getStatus());
        return m;
    }

    private static final class Template {
        final String code;
        final String title;
        final int target;
        final int rewardExp;
        final int rewardPoints;
        final String action;

        Template(String code, String title, int target, int rewardExp, int rewardPoints, String action) {
            this.code = code;
            this.title = title;
            this.target = target;
            this.rewardExp = rewardExp;
            this.rewardPoints = rewardPoints;
            this.action = action;
        }
    }
}
