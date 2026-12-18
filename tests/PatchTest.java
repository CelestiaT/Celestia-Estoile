import java.io.File;
import org.celestia.estoile.ElfSeccompPatch;

class PatchTest {
    public static void main(String[] paths) {
        for (String path : paths) {
            File file = new File(path);
            int count = ElfSeccompPatch.INSTANCE.patchFile(file);
            System.out.println(file.getName() + " patches=" + count);
            if (count == 0 || ElfSeccompPatch.INSTANCE.patchFile(file) != 0)
                throw new AssertionError("Unexpected glibc patch result");
        }
    }
}
