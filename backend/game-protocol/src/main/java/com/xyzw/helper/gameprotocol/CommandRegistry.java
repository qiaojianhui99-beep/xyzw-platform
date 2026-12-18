package com.xyzw.helper.gameprotocol;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 游戏命令注册表（对齐旧版 src/utils/xyzwWebSocket.js 的 CommandRegistry + registerDefaultCommands）。
 * 保存每个 cmd 的默认 body，发送时与 params 合并；特殊命令按旧版语义处理。
 */
public final class CommandRegistry {

    public static final String HEART_BEAT = "_sys/ack";

    private static final CommandRegistry DEFAULT = new CommandRegistry().registerDefaults();

    private final Map<String, CommandSpec> commands = new LinkedHashMap<>();

    public static CommandRegistry defaults() {
        return DEFAULT;
    }

    public Set<String> commandNames() {
        return Collections.unmodifiableSet(commands.keySet());
    }

    public boolean has(String cmd) {
        return commands.containsKey(cmd);
    }

    /**
     * 构造报文（旧版 CommandRegistry.build）。
     *
     * @param cmd    命令名
     * @param ack    已确认序号
     * @param seq    请求序号
     * @param params 覆盖/追加的请求参数，可为 null
     * @param now    消息时间（旧版 Date.now()）
     */
    public GameMessage build(String cmd, long ack, long seq, Map<String, Object> params, Instant now) {
        long time = now == null ? System.currentTimeMillis() : now.toEpochMilli();
        Map<String, Object> mergeParams = params == null ? Map.of() : params;
        if ("heart_beat".equals(cmd)) {
            return GameMessage.of(HEART_BEAT, ack, seq, time, new LinkedHashMap<>());
        }
        if ("fight_startareaarena".equals(cmd)) {
            if (!mergeParams.containsKey("targetId") || mergeParams.get("targetId") == null) {
                throw new IllegalArgumentException("fight_startareaarena requires targetId in params");
            }
            return GameMessage.of("fight_startareaarena", ack, seq, time,
                    BonCodec.encode(new LinkedHashMap<>(mergeParams)));
        }
        if ("fight_startpvp".equals(cmd)) {
            return GameMessage.of("fight_startpvp", ack, seq, time,
                    BonCodec.encode(new LinkedHashMap<>(mergeParams)));
        }
        CommandSpec spec = commands.get(cmd);
        if (spec == null) {
            throw new IllegalArgumentException("Unknown cmd: " + cmd);
        }
        Map<String, Object> merged = new LinkedHashMap<>(spec.defaults);
        merged.putAll(mergeParams);
        Object body = spec.rawBody ? merged : BonCodec.encode(merged);
        return GameMessage.of(cmd, ack, seq, time, body);
    }

    /** 默认时间版本，便于生产代码调用。 */
    public GameMessage build(String cmd, long ack, long seq, Map<String, Object> params) {
        return build(cmd, ack, seq, params, Instant.now());
    }

    private CommandRegistry register(String cmd, Map<String, Object> defaults) {
        return register(cmd, defaults, false);
    }

    private CommandRegistry register(String cmd) {
        return register(cmd, Map.of(), false);
    }

    private CommandRegistry register(String cmd, Map<String, Object> defaults, boolean rawBody) {
        commands.put(cmd, new CommandSpec(new LinkedHashMap<>(defaults), rawBody));
        return this;
    }

    private static Map<String, Object> defaults(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    private CommandRegistry registerDefaults() {
        // 心跳（真实命令名为 _sys/ack，注册表键仍为 heart_beat）
        commands.put("heart_beat", new CommandSpec(new LinkedHashMap<>(), false));

        // 角色 / 系统
        register("role_getroleinfo", defaults(
                "clientVersion", "2.21.2-fa918e1997301834-wx",
                "inviteUid", 0,
                "platform", "hortor",
                "platformExt", "mix",
                "scene", ""));
        register("system_getdatabundlever", defaults("isAudit", false));
        register("system_buygold", defaults("buyNum", 1));
        register("system_claimhangupreward");
        register("system_hangupupgrade", defaults("upgradeNum", 1));
        register("system_signinreward");
        register("system_mysharecallback", defaults("isSkipShareCard", true, "type", 2));
        register("system_custom", defaults("key", "", "value", 0));
        register("system_claimcdkreward", defaults("key", "", "platformType", "h5"));

        // 任务相关
        register("task_claimdailypoint", defaults("taskId", 1));
        register("task_claimdailyreward", defaults("rewardId", 0));
        register("task_claimweekreward", defaults("rewardId", 0));

        // 好友 / 招募
        register("friend_batch", defaults("friendId", 0));
        register("hero_recruit", defaults(
                "byClub", false, "recruitNumber", 1, "recruitType", 3));
        register("item_openbox", defaults("itemId", 2001, "number", 10));
        register("item_batchclaimboxpointreward");
        register("item_openpack");
        register("item_consume");
        register("rank_getserverrank");

        // 竞技场
        register("arena_startarea");
        register("fight_startlevel");
        register("fight_calcleveltime");
        register("fight_level", Map.of(), true);
        register("arena_getareatarget", defaults("refresh", false));
        register("arena_getarearank");

        // 商店
        register("store_goodslist", defaults("storeId", 1));
        register("store_buy", defaults("goodsId", 1));
        register("store_purchase", defaults("goodsId", 1));
        register("store_refresh", defaults("storeId", 1));
        register("store_getpurchase");
        register("store_setpurchase", defaults(
                "purchaseCnt", 1, "purchaseItemList", List.of()));
        register("store_getpurchasehistory");

        // 军团
        register("legion_getinfo");
        register("legion_signin");
        register("legion_getwarrank");
        register("legionwar_getdetails");
        register("legion_storebuygoods");
        register("legion_kickout");
        register("legion_applylist");
        register("legion_approveapply");
        register("legion_refuseapply");
        register("legion_agree");
        register("legion_ignore");
        register("legion_research");
        register("legion_resetresearch");
        register("legion_getinfobyid");
        register("legion_applyjoin", defaults("legionId", 0));
        register("legion_getarearank");
        register("saltroad_getsaltroadwartotalrank");
        register("legionwar_getgoldmonthwarrank");
        register("legion_getopponent");
        register("club_getinfo");
        register("club_gettargetteam");
        register("club_attack");
        register("club_attackmonster");
        register("club_taskclaim");
        register("legion_getbattlefield");
        register("legion_claimpayloadtask");
        register("legion_claimpayloadtaskprogress");
        register("saltroad_getwartype");
        register("saltroad_getsaltroadwargrouprank");
        register("league_getbattlefield");
        register("legion_signup");
        // 营地挑战 / 俱乐部战（覆盖先前注册）
        register("club_getinfo");
        register("club_gettargetteam", defaults("targetId", 0));
        register("club_getattackrecord");
        register("club_getdefenserecord", defaults("targetId", 0, "targetIsMirror", false));
        register("club_getgrouprank");
        register("club_getrolerank");

        // 邮件
        register("mail_getlist", defaults("category", List.of(0, 4, 5), "lastId", 0, "size", 60));
        register("mail_claimallattachment", defaults("category", 0));
        register("mail_getmtlinfo");
        register("mail_getmtlshortinfo");

        // 学习问答
        register("study_startgame");
        register("study_answer");
        register("study_claimreward", defaults("rewardId", 1));

        // 战斗相关
        register("fight_starttower");
        register("fight_startboss");
        register("fight_startlegionboss");
        register("fight_startdungeon");
        register("fight_startpvp");

        // 怪异咸将塔
        register("evotower_getinfo");
        register("evotower_fight");
        register("evotower_getlegionjoinmembers");
        register("evotower_readyfight");
        register("evotower_claimreward");
        register("mergebox_getinfo");
        register("mergebox_claimfreeenergy");
        register("mergebox_openbox");
        register("mergebox_automergeitem", defaults("actType", 1));
        register("mergebox_mergeitem", defaults("actType", 1));
        register("mergebox_claimcostprogress", defaults("actType", 1));
        register("mergebox_claimmergeprogress", defaults("actType", 1));
        register("evotower_claimtask", defaults("taskId", 1));
        register("evotower_buyenergy", defaults("energy", 1));
        register("tower_buyenergy", defaults("buyNum", 1));

        // 瓶子机器人
        register("bottlehelper_claim");
        register("bottlehelper_start", defaults("bottleType", -1));
        register("bottlehelper_stop", defaults("bottleType", -1));

        // 军团匹配 / 营地挑战和签到
        register("legionmatch_rolesignup");
        register("legionmatch_signup");
        register("legionmatch_getrank");
        register("legionmatch_getbattlerecord");
        register("legion_signin");

        // 钓鱼
        register("artifact_lottery", defaults("lotteryNumber", 1, "newFree", true, "type", 1));
        register("artifact_exchange");

        // 灯神相关
        register("genie_sweep", defaults("genieId", 1));
        register("genie_buysweep");

        // 礼包相关
        register("discount_claimreward", defaults("discountId", 1));
        register("collection_claimfreereward");
        register("card_claimreward", defaults("cardId", 1));

        // 爬塔相关
        register("tower_getinfo");
        register("tower_claimreward");

        // 队伍相关
        register("presetteam_getinfo");
        register("presetteam_getinfo");
        register("presetteam_setteam");
        register("presetteam_saveteam", defaults("teamId", 1));
        register("role_gettargetteam");
        register("hero_exchange");
        register("hero_gointobattle");
        register("hero_gobackbattle");
        register("artifact_load");
        register("artifact_unload");
        register("lordweapon_changedefaultweapon");
        register("pearl_replaceskill");
        register("pearl_exchangeskill");
        register("pearl_unloadskill");

        // 武将升级相关
        register("hero_heroupgradelevel");
        register("hero_heroupgradeorder");
        register("hero_rebirth");

        // 升星相关
        register("hero_heroupgradestar");
        register("book_upgrade");
        register("book_claimpointreward");

        // 排名相关
        register("rank_getroleinfo");

        // 梦魇相关
        register("nightmare_getroleinfo");
        register("dungeon_selecthero");
        register("bosstower_gethelprank");
        register("dungeon_buymerchant");
        // 活动 / 任务
        register("activity_get");
        register("activity_recyclewarorderrewardclaim");
        // 玄武赐福活动
        register("activity_warorderget");
        register("activity_warordertaskclaim");
        register("activity_warorderrewardclaim");
        register("activity_getlotteryinfo");
        register("activity_lottery");
        register("activity_claimsignreward");
        register("activity_commonbuygoods");
        register("legion_getpayloadtask");
        register("legion_getpayloadkillrecord");
        register("legion_getpayloadbf");
        register("legion_getpayloadrecord");
        register("warguess_getrank");
        register("warguess_startguess");
        register("warguess_getguesscoinreward");
        register("legion_payloadsignup");

        // 珍宝阁相关
        register("collection_claimfreereward");
        register("collection_goodslist");

        // 扭蛋相关
        register("gacha_drawreward", defaults("num", 1, "isGroup", false));

        // 功法
        register("legacy_getinfo");
        register("legacy_claimhangup");
        register("legacy_gift_getlist");
        register("legacy_gift_send", defaults("recipientId", 0, "itemId", 0, "quantity", 0));
        register("legacy_gift_received");
        // 安全密码验证
        register("role_commitpassword", defaults("password", "", "passwordType", 1));
        // 功法残卷发送
        register("legacy_sendgift", defaults("itemCnt", 0, "legacyUIds", List.of(), "targetId", 0));

        // 装备淬炼相关
        register("equipment_confirm", defaults(
                "heroId", 0, "part", 0, "quenchId", 0, "quenches", new LinkedHashMap<>()));
        register("equipment_quench", defaults(
                "heroId", 0, "part", 0, "quenchId", 0, "quenches", new LinkedHashMap<>(),
                "seed", 0, "skipOrange", false));
        register("equipment_updatequenchlock", defaults(
                "heroId", 0, "part", 0, "slot", 0, "isLocked", false));

        // 咸王宝库
        register("matchteam_getroleteaminfo");
        register("bosstower_getinfo");
        register("bosstower_startboss");
        register("bosstower_startbox");
        register("discount_getdiscountinfo");

        // 换皮闯关相关
        register("towers_getinfo");
        register("towers_start");
        register("towers_fight");

        // 发送游戏内消息
        register("system_sendchatmessage");

        // 盐杯竞猜
        register("saltcup26_getbetinfo");
        register("saltcup26_placebet", defaults("matchId", "", "pick", 0));

        // 换皮闯关领奖
        register("activity_startactegame", defaults("actId", 0));
        register("activity_actegamestageclaim", defaults("actId", 0));

        // 逐鹿盐山竞猜
        register("apex_getroleinfo");
        register("apex_getguesslist", defaults("scheduleId", 0, "idx", 0));
        register("apex_guess", defaults("teamId", ""));
        register("apex_get64oppomap", defaults("scheduleId", 0, "groupId", 0));
        register("apex_getvotelist");
        register("apex_vote", defaults("round", 0, "teamId", ""));

        // 特殊命令（旧版直接 commands.set 覆盖）：保留在集合中用于名称校验
        commands.put("fight_startareaarena", new CommandSpec(new LinkedHashMap<>(), false));
        return this;
    }

    private record CommandSpec(LinkedHashMap<String, Object> defaults, boolean rawBody) {
    }
}
