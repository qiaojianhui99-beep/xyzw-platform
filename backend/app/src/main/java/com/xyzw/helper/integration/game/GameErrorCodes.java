package com.xyzw.helper.integration.game;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 游戏服务器错误码字典与重试/容忍分类（对齐旧版 xyzwWebSocket.js）。
 */
public final class GameErrorCodes {

    private static final Map<Integer, String> DESCRIPTIONS = Map.ofEntries(
            Map.entry(700010, "任务未达成完成条件"),
            Map.entry(1400010, "没有购买该月卡，不能领取每日奖励"),
            Map.entry(12000116, "今日已领取免费奖励"),
            Map.entry(3300060, "扫荡条件不满足"),
            Map.entry(1300050, "请修改您的采购次数"),
            Map.entry(200020, "出了点小问题，请尝试重启游戏解决"),
            Map.entry(200160, "模块未开启"),
            Map.entry(7500140, "请先输入密码"),
            Map.entry(7500100, "密码输入错误"),
            Map.entry(7500120, "密码输入错误次数已达上限"),
            Map.entry(200400, "操作太快，请稍后再试"),
            Map.entry(200760, "当前会话已失效，请重新登录"),
            Map.entry(2300190, "今天已经签到过了"),
            Map.entry(2300370, "俱乐部商品购买数量超出上限"),
            Map.entry(400000, "物品不存在"),
            Map.entry(1500020, "能量不足"),
            Map.entry(12200020, "怪异塔存在未领取的章节奖励"),
            Map.entry(2300070, "未加入俱乐部"),
            Map.entry(3500020, "没有可领取的奖励"),
            Map.entry(400190, "没有可领取的签到奖励"),
            Map.entry(1000020, "今天已经领取过奖励了"),
            Map.entry(3300050, "购买数量超出限制"),
            Map.entry(700020, "已经领取过这个任务"),
            Map.entry(12400000, "挂机奖励领取过于频繁"),
            Map.entry(2300250, "俱乐部BOSS今日攻打次数已用完"),
            Map.entry(400010, "物品数量不足"),
            Map.entry(7900023, "已达到使用次数上限"),
            Map.entry(12300040, "没有空格子了"),
            Map.entry(12300080, "未达到解锁条件"),
            Map.entry(200330, "无效的ID"),
            Map.entry(1500040, "上座塔的奖励未领取"),
            Map.entry(1500010, "已经全部通关"),
            Map.entry(4800080, "不在规定时间内或未到报名阶段"),
            Map.entry(4800040, "俱乐部没有报名"),
            Map.entry(600020, "不满足图鉴领取条件"),
            Map.entry(2100010, "活动未开放")
    );

    /** 日常类命令中表示“已领过/无奖励/已达上限”的幂等业务码。 */
    private static final Set<Integer> IDEMPOTENT_SKIP_CODES = Set.of(
            12000116, // 今日已领取免费奖励
            2300190,  // 今天已经签到过了
            3500020,  // 没有可领取的奖励
            400190,   // 没有可领取的签到奖励
            1000020,  // 今天已经领取过奖励了
            700020,   // 已经领取过这个任务
            12400000  // 挂机奖励领取过于频繁
    );

    private static final Pattern FATAL_CLOSE_REASON =
            Pattern.compile("token|expired|other login|kick|replaced|conflict|登录|过期");

    private GameErrorCodes() {
    }

    public static String describe(int code, String serverHint) {
        String mapped = DESCRIPTIONS.get(code);
        if (mapped != null) {
            return mapped;
        }
        if (serverHint != null && !serverHint.isBlank()) {
            return serverHint;
        }
        return "未知错误";
    }

    public static boolean isIdempotentSkipCode(int code) {
        return IDEMPOTENT_SKIP_CODES.contains(code);
    }

    public static boolean isSessionFatalCode(int code) {
        return code == 200760;
    }

    /** 指标标签只允许已知固定错误码；未知错误码由调用方统一归入 other。 */
    public static boolean isKnownCode(int code) {
        return DESCRIPTIONS.containsKey(code);
    }

    public static boolean isFatalCloseReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return false;
        }
        return FATAL_CLOSE_REASON.matcher(reason.toLowerCase(Locale.ROOT)).find();
    }
}
