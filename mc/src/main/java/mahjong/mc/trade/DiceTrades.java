package mahjong.mc.trade;

import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraftforge.event.village.VillagerTradesEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.mc.MahjongMod;
import mahjong.mc.registry.ModItems;

/**
 * 村民卖骰子：**石匠（Mason）1 级**，2 个绿宝石换 1 颗。
 *
 * <p>为什么要有这条：麻将桌的配方是「1 骰子 + 4 木板」，而骰子在此之前不存在（只有渲染层用的贴图）。
 * 把它挂到村民身上，等于给"普通人怎么开始玩"一条自然路径：找石匠买骰子 → 砍树 → 合成桌子 →
 * 4 皮革做钱包 → 装钻石入座。</p>
 *
 * <p>为什么是石匠：骰子是刻出来的，石匠卖石制品最贴；而且石匠在任何一个村子里都找得到，
 * 不用新增职业和工位（那要一整套 POI / 贴图 / 交易档位，收益不抵成本）。</p>
 *
 * <p>价格：2 绿宝石 / 1 颗，最多 12 次，2 点经验 —— 一张桌子只要一颗，够一村人玩很久。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class DiceTrades {

    /** 一次交易最多卖几颗（防止刷卡：一颗就够一张桌子）。 */
    private static final int MAX_USES = 12;
    /** 给村民多少经验。 */
    private static final int XP = 2;

    private DiceTrades() {
    }

    @SubscribeEvent
    public static void onVillagerTrades(VillagerTradesEvent event) {
        if (event.getType() != VillagerProfession.MASON) {
            return;
        }
        event.getTrades().get(1).add((trader, random) -> new MerchantOffer(
                new ItemStack(Items.EMERALD, 2),
                new ItemStack(ModItems.DICE.get(), 1),
                MAX_USES, XP, 0.05f));
    }
}
