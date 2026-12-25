package com.xyzw.helper.task;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class StudyQuizTest {
    private static final long NOW = 1797984000000L;
    private static class Ops implements BatchOps {
        final List<String> calls = new ArrayList<>();
        final Map<String, Long> metrics = new LinkedHashMap<>();
        List<Map<String, Object>> questions = List.of(Map.of("id", 11, "question", "题 目"));
        Map<String, Object> result = Map.of("success", true);
        Map<String, Object> levelState = Map.of("battleTime", 1, "currLevel", 1200);
        boolean done;
        boolean initialZero;
        boolean cancel;
        boolean lastWeekDone;
        boolean afterMissingScore;
        Integer afterScoreOverride;
        boolean failOnReadback;
        int answers;
        public Map<String, Object> send(String cmd, Map<String, Object> params) {
            if (cancel && answers > 0) throw new RunCanceledException("stop");
            calls.add(cmd);
            return switch (cmd) {
                case "study_startgame" -> Map.of("role", Map.of("study", Map.of("id", 7)), "questionList", questions);
                case "study_answer" -> {
                    assertEquals(List.of(2), params.get("option"));
                    answers++;
                    yield Map.of();
                }
                case "fight_calcleveltime" -> levelState;
                case "fight_level" -> result;
                default -> Map.of();
            };
        }
        public void metric(String key, long value) { metrics.put(key, value); }
        public Map<String, Object> role() {
            if (answers > 0 && failOnReadback) throw new StepUnknownResultException("network dropped");
            if (answers > 0 && afterMissingScore) return Map.of("study", Map.of("beginTime", NOW / 1000));
            if (answers > 0 && afterScoreOverride != null) {
                return Map.of("study", Map.of("maxCorrectNum", afterScoreOverride, "beginTime", NOW / 1000));
            }
            if (lastWeekDone && answers == 0) {
                long lastWeekSec = NOW / 1000 - 8L * 86400;
                return Map.of("study", Map.of("maxCorrectNum", 10, "beginTime", lastWeekSec));
            }
            if (initialZero && answers == 0) return Map.of("study", Map.of("maxCorrectNum", 0L));
            return Map.of("study", Map.of("maxCorrectNum", done || answers > 0 ? 10 : 0, "beginTime", NOW / 1000));
        }
        public long serverTime() { return NOW; }
        public void log(String level, String text) {}
        public void sleep(long ms) {}
        public void formation(int id, String label, Runnable action) { fail(); }
        public void fish(int count, int type, boolean exchange) { fail(); }
        public void arena(int count, int team) { fail(); }
    }
    private final Ops ops = new Ops();
    private final StudyQuiz.Bank bank = new StudyQuiz.Bank();

    @Test void bankLoadedAndCompletedAccountSkips() {
        assertTrue(StudyQuiz.Bank.load().size() >= 570);
        ops.done = true;
        assertThrows(ActionSkipped.class, () -> StudyQuiz.run(ops, true));
        assertTrue(ops.calls.isEmpty());
    }

    @Test void exactMatchScoresAndClaimsRewards() {
        bank.add("题目", 2);
        StudyQuiz.run(ops, true, bank);
        assertEquals(1, ops.answers);
        assertEquals(10, Collections.frequency(ops.calls, "study_claimreward"));
    }

    @Test void freshAccountAndRewardsSwitchedOff() {
        ops.initialZero = true;
        bank.add("题目", 2);
        StudyQuiz.run(ops, false, bank);
        assertEquals(List.of("study_startgame", "study_answer"), ops.calls);
    }

    @Test void conflictsAndUnexpectedQuestionsNeverGuess() {
        bank.add("题目", 2);
        bank.add("题 目", 1);
        assertThrows(ActionSkipped.class, () -> StudyQuiz.run(ops, true, bank));
        ops.questions = List.of(Map.of("id", 1, "question", "未知"));
        assertThrows(ActionSkipped.class, () -> StudyQuiz.run(ops, true, bank));
        assertEquals(0, ops.answers);
    }

    @Test void cancelNeverClaimsReward() {
        bank.add("题目", 2);
        ops.cancel = true;
        ops.questions = List.of(Map.of("id", 1, "question", "题目"), Map.of("id", 2, "question", "题目"));
        assertThrows(RunCanceledException.class, () -> StudyQuiz.run(ops, true, bank));
        assertEquals(List.of("study_startgame", "study_answer"), ops.calls);
    }

    @Test void crossWeekResetsPreviousTenScoreAndCompletesCurrentWeek() {
        bank.add("题目", 2);
        ops.lastWeekDone = true;
        StudyQuiz.run(ops, false, bank);
        assertEquals(1, ops.answers);
        assertEquals(List.of("study_startgame", "study_answer"), ops.calls);
    }

    @Test void explicitOptionsDuplicateIdsAndBlankQuestionSkipWholeBatch() {
        bank.add("题目", 2);
        ops.questions = List.of(Map.of("id", 1, "question", "题目", "options", List.of("A", "B")));
        assertThrows(ActionSkipped.class, () -> StudyQuiz.run(ops, true, bank));
        ops.questions = List.of(Map.of("id", 1, "question", "题目", "optionList", List.of("A", "B")));
        assertThrows(ActionSkipped.class, () -> StudyQuiz.run(ops, true, bank));
        ops.questions = List.of(Map.of("id", 1, "question", "题目"), Map.of("id", 1, "question", "题目"));
        assertThrows(ActionSkipped.class, () -> StudyQuiz.run(ops, true, bank));
        ops.questions = List.of(Map.of("id", 1, "question", "   "));
        assertThrows(ActionSkipped.class, () -> StudyQuiz.run(ops, true, bank));
        assertEquals(0, ops.answers, "任意异常题型必须整组不提交");
    }

    @Test void missingScoreOrNetworkDropMarksUnknownAndPartialScoreFailsWithoutFakeSuccess() {
        bank.add("题目", 2);
        ops.afterMissingScore = true;
        assertThrows(StepUnknownResultException.class, () -> StudyQuiz.run(ops, true, bank));
        assertFalse(ops.calls.contains("study_claimreward"));

        ops.afterMissingScore = false;
        ops.failOnReadback = true;
        assertThrows(StepUnknownResultException.class, () -> StudyQuiz.run(ops, true, bank));
        assertFalse(ops.calls.contains("study_claimreward"));

        ops.failOnReadback = false;
        ops.afterScoreOverride = 6;
        assertThrows(StepExecutionException.class, () -> StudyQuiz.run(ops, false, bank));
    }

    @Test void pushStopsAtLimitOrUnknown() {
        LevelActions.push(ops, 2, 0);
        assertEquals(2, Collections.frequency(ops.calls, "fight_level"));
        assertEquals(2L, ops.metrics.get("clearedLevels"));
        assertEquals(1200L, ops.metrics.get("currLevel"));
        assertEquals(0L, ops.metrics.get("consecutiveFailures"));
        assertEquals(1L, ops.metrics.get("battleTimeSec"));

        ops.result = Map.of("isWin", false);
        assertThrows(StepExecutionException.class, () -> LevelActions.push(ops, 2, 1));
        assertEquals(4, Collections.frequency(ops.calls, "fight_level"));
        assertEquals(2L, ops.metrics.get("consecutiveFailures"));

        ops.result = Map.of();
        assertThrows(StepUnknownResultException.class, () -> LevelActions.push(ops, 2, 1));
        assertEquals(5, Collections.frequency(ops.calls, "fight_level"));
    }

    @Test void manualActionsCannotBeScheduled() {
        for (String action : StepPlanner.PRESET_GAME_ACTIONS) {
            if (StepPlanner.manualOnly(action)) {
                assertThrows(StepExecutionException.class, () ->
                        StepPlanner.validateAction(action, Map.of("confirmed", true), false));
            }
        }
        assertThrows(StepExecutionException.class, () -> StepPlanner.validateAction("use_torch", Map.of(), true));
    }
}
