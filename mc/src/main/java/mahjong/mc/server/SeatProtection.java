package mahjong.mc.server;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.LivingKnockBackEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.game.Table;
import mahjong.mc.MahjongMod;

/**
 * F 组：<b>入座完全免伤</b>。
 *
 * <h2>规则（2026-12-03 已定）</h2>
 *
 * <p>坐着打牌的人被钉在座位上、跑不掉，所以<b>任何伤害都不吃</b>：实体攻击、弹射物、
 * 爆炸、岩浆、火焰、摔落、溺水、饥饿、药水……全部免疫。
 * <b>只保留两条</b>：{@code /kill} 与虚空 —— 它们走
 * {@link DamageTypes#FELL_OUT_OF_WORLD} / {@link DamageTypes#GENERIC_KILL}，
 * 是运维和"人不该被永久卡住"的出口。</p>
 *
 * <h2>为什么两个事件都订阅</h2>
 *
 * <p>{@link LivingAttackEvent} 是"伤害还没进 {@code hurt} 之前"，取消它连击退、音效、
 * 无敌帧都不会发生 —— 这是主路径。{@link LivingHurtEvent} 补的是"有代码绕过
 * {@code hurt} 前半段、直接走 {@code actuallyHurt}"的模组；两个都取消，才不会出现
 * "打你不掉血但会被弹飞"或反过来的半套免疫。</p>
 *
 * <h2>判断"坐着"用服务端的座位登记</h2>
 *
 * <p>{@link ServerTables#seatedTable(ServerPlayer)} 是 SEATED（UUID → 维度 + 坐标）查出来的
 * 那张桌子；再确认座位上确实是这个人（桌子可能刚被拆、SEATED 还没来得及清）。不看玩家
 * 当前坐标，也不看客户端状态 —— 客户端说"坐着"不算数。</p>
 *
 * <p>开关：{@code -Dmahjong.seatedProtection=off}（默认 {@code all}）。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SeatProtection {

    /** {@code off} / {@code false} / {@code 0} 关掉；其余（含缺省）都是全免。 */
    private static final boolean ENABLED = enabled(
            System.getProperty("mahjong.seatedProtection", "all"));

    private SeatProtection() {
    }

    @SubscribeEvent
    public static void onAttack(LivingAttackEvent event) {
        if (protectedFrom(event.getEntity(), event.getSource())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onHurt(LivingHurtEvent event) {
        if (protectedFrom(event.getEntity(), event.getSource())) {
            event.setAmount(0f);
            event.setCanceled(true);
        }
    }

    /**
     * 击退是独立的另一条路（爆炸、击退附魔、模组自己 {@code knockback()}）：
     * 伤害被取消不等于不会被推。坐着的人被钉在座位上，推一下就会离开锚点，所以也取消。
     */
    @SubscribeEvent
    public static void onKnockback(LivingKnockBackEvent event) {
        if (isSeated(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    /**
     * 这个实体这一次伤害要不要免掉。
     *
     * <p>独立成方法只是为了把"白名单 + 座位判断"写成一条可读的表达式；
     * 真正的验收在 {@code DevSeatProtect}（真实集成服务端里 dispatch 伤害）。</p>
     */
    static boolean protectedFrom(LivingEntity entity, DamageSource source) {
        if (!ENABLED || source == null) {
            return false;
        }
        // /kill 与虚空：保留。两者都是"人不该被永远卡在座位上"的出口。
        if (source.is(DamageTypes.FELL_OUT_OF_WORLD) || source.is(DamageTypes.GENERIC_KILL)) {
            return false;
        }
        return isSeated(entity);
    }

    /** 这个人现在是不是"坐着的"（服务端座位登记 + 座位上确实是本人）。 */
    private static boolean isSeated(LivingEntity entity) {
        if (!ENABLED || !(entity instanceof ServerPlayer player)
                || player.level().isClientSide) {
            return false;
        }
        Table table = ServerTables.seatedTable(player);
        return table != null && table.seatOf(player.getUUID()) != null;
    }

    private static boolean enabled(String raw) {
        if (raw == null) {
            return true;
        }
        return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "off", "false", "0", "none" -> false;
            default -> true;
        };
    }
}
