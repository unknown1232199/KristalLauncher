package org.gmrunner.app;

import android.app.AlertDialog;
import android.os.Build;
import android.view.DisplayCutout;
import android.view.WindowInsets;

import org.libsdl.app.SDLActivity;

/** SDL host activity for the GameMaker runtime embedded in Kristal Launcher. */
public class GameActivity extends SDLActivity {
    public static final String EXTRA_GAME = "game";

    @Override
    protected String[] getLibraries() {
        return new String[] {"SDL2", "main"};
    }

    @Override
    protected String[] getArguments() {
        String game = getIntent().getStringExtra(EXTRA_GAME);
        return game == null ? new String[0] : new String[] {game};
    }

    public int[] safeInsets() {
        int[] out = new int[4];
        if (Build.VERSION.SDK_INT >= 28) {
            WindowInsets insets = getWindow().getDecorView().getRootWindowInsets();
            DisplayCutout cutout = insets == null ? null : insets.getDisplayCutout();
            if (cutout != null) {
                out[0] = cutout.getSafeInsetLeft();
                out[1] = cutout.getSafeInsetTop();
                out[2] = cutout.getSafeInsetRight();
                out[3] = cutout.getSafeInsetBottom();
            }
        }
        return out;
    }

    public boolean showMenu(String json) {
        runOnUiThread(() -> new AlertDialog.Builder(this)
            .setTitle("gmRunner")
            .setMessage("Juego pausado")
            .setPositiveButton("Reanudar", (dialog, which) -> nativeMenuResult(0))
            .setNegativeButton("Salir", (dialog, which) -> nativeMenuResult(1))
            .setOnCancelListener(dialog -> nativeMenuResult(0))
            .show());
        return true;
    }

    private static native void nativeMenuResult(int result);
}
