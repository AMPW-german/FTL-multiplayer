package xyz.znix.xftl.web;

import org.teavm.jso.JSBody;
import org.teavm.jso.typedarrays.ArrayBuffer;
import org.teavm.jso.typedarrays.Int8Array;
import xyz.znix.xftl.game.MainGame;
import xyz.znix.xftl.game.SaveTransfer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * The browser version's entry point (see web/build.gradle.kts). The page
 * (index.html) has the player pick their ftl.dat, reads it, and only then
 * starts this, with it in window.ftlDat.
 */
public final class WebMain {
    private WebMain() {
    }

    // Where ftl.dat goes in TeaVM's in-memory file system
    private static final String FTL_DAT = "/ftl.dat";

    public static void main(String[] args) throws IOException {
        System.out.println("XFTL in the browser");

        // Put the player's ftl.dat where the game looks for it (see
        // MainGame.findFtlDat), in TeaVM's in-memory file system
        byte[] data = Int8Array.create(ftlDat()).toJavaArray();
        System.out.println("ftl.dat is " + data.length + " bytes");
        try (FileOutputStream out = new FileOutputStream(new File(FTL_DAT))) {
            out.write(data);
        }
        System.setProperty("xftl.datafile-path", FTL_DAT);
        // The frames a second in the bottom-left corner, as a prototype's
        // worth watching (see XftlDebug.showFps)
        System.setProperty("xftl.show-fps", "1");
        // The game reads its own copy from now on: let the browser free the page's
        data = null;
        forget("ftlDat");

        // The saves from last time, from IndexedDB (see WebSaves), and the
        // options' Export and Import for the saved game (see SaveTransfer)
        WebSaves.restore();
        SaveTransfer.setPlatform(new WebSaveTransfer());

        MainGame game = new MainGame(new MainGame.CommandLineArgs());
        new WebGameContainer(game).start();
    }

    @JSBody(script = "return window.ftlDat;")
    private static native ArrayBuffer ftlDat();

    // Drop the page's reference to something it loaded for the game (the
    // game having copied it), so its memory can be freed
    @JSBody(params = "name", script = "window[name] = null;")
    private static native void forget(String name);
}
