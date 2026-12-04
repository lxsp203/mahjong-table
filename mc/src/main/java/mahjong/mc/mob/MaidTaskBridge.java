package mahjong.mc.mob;

import net.minecraft.world.entity.LivingEntity;

/**
 * TLM 工作模式的<b>可选桥</b>：主代码不 import 任何 TLM 类，TLM 不在时整条路径返回 false。
 *
 * <p>实现类 {@code mahjong.mc.mob.tlm.TlmMaidBridge} 只在一个单独的 source set
 * （{@code src/tlm/java}）里编译；构建时没有 TLM jar 就不会有这个类，这里
 * {@link #load()} 会安静地回落到 {@link #NONE}。这样主 jar 仍然可以不带 TLM 启动。</p>
 */
public interface MaidTaskBridge {

    /** TLM 不在 / 集成未编译时的空实现。 */
    MaidTaskBridge NONE = new MaidTaskBridge() {
        @Override
        public boolean isMahjongTask(LivingEntity entity) {
            return false;
        }

        @Override
        public boolean setMahjongTask(LivingEntity entity) {
            return false;
        }
    };

    /** 这只女仆当前的工作模式是不是「打麻将」。 */
    boolean isMahjongTask(LivingEntity entity);

    /** 把这只女仆切到「打麻将」；成功返回 true（TLM 任务没注册时 false）。 */
    boolean setMahjongTask(LivingEntity entity);

    static MaidTaskBridge get() {
        return Holder.INSTANCE;
    }

    /** 懒加载：第一次用到时才尝试加载 TLM 实现，失败只回落，不影响村民。 */
    final class Holder {
        private static final MaidTaskBridge INSTANCE = load();

        private static MaidTaskBridge load() {
            try {
                Class<?> type = Class.forName("mahjong.mc.mob.tlm.TlmMaidBridge");
                return (MaidTaskBridge) type.getDeclaredConstructor().newInstance();
            } catch (Throwable ignored) {
                return NONE;
            }
        }

        private Holder() {
        }
    }
}
