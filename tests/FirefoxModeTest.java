import java.nio.file.Files;
import java.nio.file.Path;
import org.celestia.estoile.FirefoxMode;

class FirefoxModeTest {
    public static void main(String[] args) throws Exception {
        var mode = FirefoxMode.INSTANCE;
        Path root = Files.createTempDirectory("firefox-mode");
        Path source = root.resolve("usr/share/applications/firefox-esr.desktop");
        Path prefs = root.resolve("etc/firefox-esr/estoile-vsync.js");
        Path entry = root.resolve("run/estoile/firefox/applications/firefox-esr.desktop");
        Files.createDirectories(source.getParent());
        Files.createDirectories(prefs.getParent());
        String original = "[Desktop Entry]\nExec=/usr/lib/firefox-esr/firefox-esr %u\n";
        Files.writeString(source, original);
        assert !mode.prepare(root.toFile(), false);
        assert !Files.exists(prefs);
        assert mode.prepare(root.toFile(), true);
        assert Files.readString(source).equals(original);
        assert Files.readString(entry).endsWith("LIBGL_KOPPER_DRI2=true /usr/lib/firefox-esr/firefox-esr %u\n");
        assert Files.readString(prefs).contains("widget.wayland.vsync.enabled");
        assert !mode.prepare(root.toFile(), false);
        assert !Files.exists(prefs);
        Files.writeString(prefs, "// local preference");
        assert !mode.prepare(root.toFile(), true);
        assert !mode.prepare(root.toFile(), false);
        assert Files.readString(prefs).equals("// local preference");
        try (var paths = Files.walk(root)) {
            for (var p : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
        }
        System.out.println("Firefox experiment staging and fallback passed");
    }
}
