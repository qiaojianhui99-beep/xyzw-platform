package com.xyzw.helper.task;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.xyzw.helper.task.BatchActionSupport.*;

final class DreamShop {
    private DreamShop() {}

    private static final String[][] PRODUCTS = {
            {"进阶石", "精铁", "木质宝箱", "青铜宝箱", "普通鱼竿", "咸神门票", "咸神火把"},
            {"梦魇晶石", "进阶石", "精铁", "黄金宝箱", "黄金鱼竿", "招募令", "橙将碎片", "紫将碎片"},
            {"梦魇晶石", "铂金宝箱", "黄金鱼竿", "招募令", "红将碎片", "橙将碎片", "红将碎片", "普通鱼竿"}
    };
    private static final Set<Integer> GOLD_PRODUCTS = Set.of(15, 16, 26, 27, 35, 36, 37);

    private record Offer(int position, Integer price) {}

    private static Offer offer(BatchOps ops, int shop, int index) {
        var role = ops.role();
        var merchant = map(map(role.get("dungeon")).get("merchant"));
        var raw = lookup(merchant, shop);
        if (!(raw instanceof List<?> slots)) throw new ActionSkipped("当前商人没有可核对的商品");
        for (int pos = 0; pos < slots.size(); pos++) {
            var slot = slots.get(pos);
            // 旧版常见的纯索引数组没有价格信息，只能预览。
            if (Integer.valueOf(index).equals(integralIntOrNull(slot))) return new Offer(pos, null);
            var item = map(slot);
            if (!Integer.valueOf(index).equals(integralIntOrNull(item.get("index")))) continue;
            boolean gold = "gold".equals(item.get("currency")) && GOLD_PRODUCTS.contains(shop * 10 + index);
            Integer price = gold ? positiveIntOrNull(item.get("price")) : null;
            if (integralLong(role.get("levelId"), 0, "关卡信息无效") < 4000) price = null;
            return new Offer(pos, price);
        }
        throw new ActionSkipped("所选梦境商品未上架或已购买");
    }

    static void execute(BatchOps ops, int shop, int index, int budget) {
        ActivityActions.checkDreamWindow(ops);
        var offer = offer(ops, shop, index);
        String name = PRODUCTS[shop - 1][index];
        ops.log("INFO", "梦境商人 " + shop + " · " + name + " · "
                + (offer.price == null ? "无法核实金币报价或购买条件，仅预览" : offer.price + " 金币"));
        if (budget == 0) return;
        if (offer.price == null || offer.price > budget) ops.skip("报价不明或超过金币预算，未购买");
        if (!offer.equals(offer(ops, shop, index))) ops.skip("商品位置或价格变化，已停止");
        var result = ops.send("dungeon_buymerchant", Map.of("id", shop, "index", index, "pos", offer.position));
        if (!ActivityActions.hasRewards(result)) throw new StepUnknownResultException("商品购买未收到奖励确认");
        ops.log("INFO", "梦境商品已购买 1 件：" + name);
    }
}
