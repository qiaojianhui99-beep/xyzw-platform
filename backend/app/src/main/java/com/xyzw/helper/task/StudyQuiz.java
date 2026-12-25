package com.xyzw.helper.task;

import tools.jackson.databind.json.JsonMapper;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.xyzw.helper.task.BatchActionSupport.map;

/** 每次执行独立读取当前账号进度，题库仅在服务端使用。 */
final class StudyQuiz {
    private StudyQuiz() {}
    private record Answer(Object id, int option) {}

    static final class Bank {
        private final Map<String, Integer> answers = new HashMap<>();

        void add(String text, int option) {
            String key = canonical(text);
            if (!key.isBlank() && (option == 1 || option == 2)) {
                answers.merge(key, option, (a, b) -> a.equals(b) ? a : 0);
            }
        }

        int lookup(String text) {
            return answers.getOrDefault(canonical(text), 0);
        }

        int size() { return answers.size(); }

        private static String canonical(String text) {
            return text.replaceAll("[\\s\\p{Z}]+", "").toLowerCase(Locale.ROOT);
        }

        static Bank load() {
            var bank = new Bank();
            try (var stream = Bank.class.getResourceAsStream("/study/questions.json")) {
                if (stream == null) return bank;
                JsonMapper.builder().build().readTree(stream).properties().forEach(
                        e -> bank.add(e.getKey(), e.getValue().asInt()));
                return bank;
            } catch (Exception ignored) {
                return new Bank();
            }
        }
    }

    private static final Bank BANK = Bank.load();

    private static int weeklyScore(Map<String, Object> study, long now) {
        if (study.isEmpty()) return 0;
        Integer score = BatchActionSupport.integralIntOrNull(study.get("maxCorrectNum"));
        if (Integer.valueOf(0).equals(score)) return 0;
        if (score == null || score < 0 || score > 10
                || !(study.get("beginTime") instanceof Number start) || now <= 0) {
            throw new StepExecutionException("无法核对本周答题记录");
        }
        long time = start.longValue();
        var zone = BatchActionSupport.SERVER_ZONE;
        long monday = Instant.ofEpochMilli(now).atOffset(zone).toLocalDate()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay().toEpochSecond(zone);
        if (time > 100000000000L) time /= 1000;
        if (time > now / 1000 + 60) throw new StepExecutionException("答题时间晚于服务器时间");
        return time >= monday ? score : 0;
    }

    private static boolean validId(Object id) {
        return id instanceof Number n && n.longValue() > 0 || id instanceof String s && !s.isBlank();
    }

    static void run(BatchOps ops, boolean claimRewards) {
        run(ops, claimRewards, BANK);
    }

    static void run(BatchOps ops, boolean claimRewards, Bank bank) {
        if (bank.size() == 0) throw new StepExecutionException("答题题库不可用");
        var role = ops.role();
        if (role.isEmpty()) throw new StepExecutionException("未取得答题账号进度");
        int before = weeklyScore(map(role.get("study")), ops.serverTime());
        if (before >= 10) {
            ops.skip("本周答题已完成");
            return;
        }
        var body = ops.send("study_startgame", Map.of());
        var study = map(map(body.get("role")).get("study"));
        var id = study.get("id");
        if (!validId(id) || !(body.get("questionList") instanceof List<?> questions)
                || questions.isEmpty() || questions.size() > 10) {
            throw new StepExecutionException("题目或答题记录不完整，请在游戏内核对");
        }
        var seen = new HashSet<String>();
        var answers = new ArrayList<Answer>();
        for (var entry : questions) {
            var item = map(entry);
            Object qid = item.get("id");
            int idx = answers.size() + 1;
            if (!validId(qid) || !seen.add(qid.toString())) {
                ops.skip("第 " + idx + " 题题号无效或重复，本组未提交");
                return;
            }
            if (!(item.get("question") instanceof String text) || text.isBlank()) {
                ops.skip("第 " + idx + " 题题干为空，本组未提交");
                return;
            }
            if (item.containsKey("options") || item.containsKey("optionList")) {
                ops.skip("第 " + idx + " 题包含显式选项列表，本组未提交");
                return;
            }
            int opt = bank.lookup(text);
            if (opt == 0) {
                ops.skip("第 " + idx + " 题未收录或存在冲突，本组未提交：" + text);
                return;
            }
            answers.add(new Answer(qid, opt));
        }
        int count = 0;
        for (var answer : answers) {
            ops.send("study_answer", Map.of("id", id, "option", List.of(answer.option()),
                    "questionId", List.of(answer.id())));
            ops.log("INFO", "已提交答题 " + (++count) + "/" + answers.size());
        }
        ops.sleep(1500);
        var after = map(ops.role().get("study"));
        if (!after.containsKey("maxCorrectNum")) throw new StepUnknownResultException("答题结果未确认，请核对进度");
        int score = weeklyScore(after, ops.serverTime());
        ops.log("INFO", "本周答题最高正确数 " + score + "/10");
        if (claimRewards) {
            for (int reward = 1; reward <= score; reward++) {
                try {
                    ops.send("study_claimreward", Map.of("rewardId", reward));
                } catch (ActionSkipped ignored) {
                    ops.log("INFO", "答题奖励 " + reward + " 无可领取项");
                }
            }
        }
        if (score < 10) throw new StepExecutionException("本周答题未满 10 题，请核对题库和游戏内结果");
    }
}
