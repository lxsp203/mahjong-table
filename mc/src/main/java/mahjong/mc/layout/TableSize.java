package mahjong.mc.layout;

/** 布局和动作采用原桌的模型单位。这里统一换算到方块，并保留旧存档的 part 编号。 */
public enum TableSize {
    LEGACY(5, 0, .85),
    STANDARD(4, 25, .96);

    public final int side, first;
    public final float half, scale, lift;
    public final double top;

    TableSize(int side, int first, double top) {
        this.side = side;
        this.first = first;
        this.top = top;
        half = side * .5f;
        scale = (float) (side / TableGeom.TABLE_SIZE);
        lift = (float) (top - TableGeom.TABLE_TOP_Y * scale);
    }

    public static TableSize of(int part) {
        return part >= STANDARD.first ? STANDARD : LEGACY;
    }

    public int part(int x, int z) { return first + x + side * z; }
    public int dx(int part) { return (part - first) % side; }
    public int dz(int part) { return (part - first) / side; }

    public float seatedPitch() {
        double distance = scale * TableGeom.eyeToHandHorizontal();
        return (float) Math.toDegrees(Math.atan2(TableGeom.EYE_Y - top, distance));
    }

    public double[] seat(int index) {
        double[] a = TableGeom.seatAnchor(index);
        a[0] *= scale;
        a[1] *= scale;
        return a;
    }
}
