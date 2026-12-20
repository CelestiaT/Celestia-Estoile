// Run after :app:compileReleaseKotlin with tests/scale-modes.sh.
import java.util.List;
import org.celestia.estoile.PlasmaProfile;

class ScaleModes {
    public static void main(String[] args) {
        var profile = PlasmaProfile.INSTANCE;
        if (!profile.getWidths().contains(2800) || PlasmaProfile.DEFAULT_WIDTH != 2100) throw new AssertionError();
        if (!profile.getScales().equals(List.of(100,125,150,175,200,250))) throw new AssertionError();
        for (var w : profile.getWidths()) {
            int h = (w * 1840 + 2800) / 5600 * 2;
            for (int percent : profile.getScales()) {
                int scale = percent * 120 / 100;
                for (int nominal : new int[]{w, h}) {
                    int pixels = profile.modePixels(nominal, scale);
                    int logical = (pixels * 120 + scale / 2) / scale;
                    if (Math.round(logical * percent / 100.0) != pixels ||
                            Math.abs(pixels - nominal) > 1) throw new AssertionError(nominal + "@" + percent);
                }
            }
        }
        System.out.println("All desktop mode sizes round-trip through nested KWin");
    }
}
