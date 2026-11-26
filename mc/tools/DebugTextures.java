import java.awt.image.BufferedImage;
import java.io.File;

import javax.imageio.ImageIO;

/**
 * 临时调试贴图：把三张桌子贴图刷成纯色，用来定位"哪个面用了哪张图"。
 *
 * <pre>
 *   table_top.png  纯绿 (0,255,0)
 *   table_wood.png 纯红 (255,0,0)
 *   table_gold.png 纯蓝 (0,0,255)
 * </pre>
 *
 * <p>截一张游戏图，看每个面是什么颜色，就知道绑定对不对了。
 * 看完运行 {@code gen-textures.bat} 把正式贴图重新生成回来。</p>
 */
public final class DebugTextures {

    private static final int N = 64;

    private DebugTextures() {
    }

    public static void main(String[] args) throws Exception {
        File dir = new File("src/main/resources/assets/mahjong/textures/block");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建目录 " + dir.getAbsolutePath());
        }
        solid(dir, "table_top.png", 0x00FF00);
        solid(dir, "table_wood.png", 0xFF0000);
        solid(dir, "table_gold.png", 0x0000FF);
        System.out.println("已写入纯色调试贴图：顶面=绿 木料=红 金料=蓝");
    }

    private static void solid(File dir, String name, int rgb) throws Exception {
        BufferedImage img = new BufferedImage(N, N, BufferedImage.TYPE_INT_ARGB);
        int argb = 0xFF000000 | rgb;
        for (int y = 0; y < N; y++) {
            for (int x = 0; x < N; x++) {
                img.setRGB(x, y, argb);
            }
        }
        ImageIO.write(img, "PNG", new File(dir, name));
    }
}
