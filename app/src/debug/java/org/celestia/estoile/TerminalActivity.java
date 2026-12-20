package org.celestia.estoile;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;

public class TerminalActivity extends Activity implements TerminalSessionClient, TerminalViewClient {
    private TerminalView view;
    private TerminalSession session;
    private LinearLayout keys;
    private int font;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView status = new TextView(this);
        status.setText("正在准备 Debian 13…");
        status.setTextSize(18);
        status.setPadding(48,48,48,48);
        setContentView(status);
        boolean admin = getIntent().getBooleanExtra("admin", false);
        new Thread(() -> {
            try {
                DebianRuntime.Shell shell = DebianRuntime.INSTANCE.prepare(getApplicationContext(), admin);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) open(shell, admin);
                });
            } catch (Exception e) {
                Log.e("Estoile", "Debian startup", e);
                runOnUiThread(() -> status.setText("Debian 启动失败\n" + e));
            }
        }, "debian-install").start();
    }

    private void open(DebianRuntime.Shell shell, boolean admin) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        view = new TerminalView(this, null);
        view.setTerminalViewClient(this);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        font = Math.round(15 * getResources().getDisplayMetrics().density);
        view.setTextSize(font);
        view.setTypeface(Typeface.create(Typeface.MONOSPACE, 550, false));
        layout.addView(view, new LinearLayout.LayoutParams(-1,0,1));
        keys = new LinearLayout(this);
        key(admin ? "root · 退出" : "退出", this::finish);
        key("ESC", () -> session.write("\033"));
        key("Tab", () -> session.write("\t"));
        key("Ctrl+C", () -> session.write("\003"));
        key("↑", () -> session.write("\033[A"));
        key("↓", () -> session.write("\033[B"));
        key("←", () -> session.write("\033[D"));
        key("→", () -> session.write("\033[C"));
        key("粘贴", () -> onPasteTextFromClipboard(session));
        key("键盘", () -> onSingleTapUp(null));
        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setFillViewport(true);
        strip.addView(keys);
        layout.addView(strip);
        session = new TerminalSession(shell.getArgv()[0], shell.getCwd(), shell.getArgv(),
            shell.getEnv(), 3000, this);
        setContentView(layout);
        view.attachSession(session);
        view.requestFocus();
    }

    private void key(String title, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setFocusable(false);
        button.setOnClickListener(v -> action.run());
        keys.addView(button, new LinearLayout.LayoutParams(-2,-2,1));
    }

    @Override protected void onDestroy() {
        if (session != null && session.getPid() > 0) session.finishIfRunning();
        super.onDestroy();
    }
    public void onTextChanged(TerminalSession s) { view.onScreenUpdated(); }
    public void onTitleChanged(TerminalSession s) {}
    public void onSessionFinished(TerminalSession s) {
        Log.i("Estoile", "Shell exited " + s.getExitStatus());
        view.onScreenUpdated();
    }
    public void onCopyTextToClipboard(TerminalSession s, String text) {
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Terminal", text));
    }
    public void onPasteTextFromClipboard(TerminalSession s) {
        ClipData data = getSystemService(ClipboardManager.class).getPrimaryClip();
        if (data != null && data.getItemCount() > 0 && s.getEmulator() != null)
            s.getEmulator().paste(data.getItemAt(0).coerceToText(this).toString());
    }
    public void onBell(TerminalSession s) {}
    public void onColorsChanged(TerminalSession s) { view.invalidate(); }
    public void onTerminalCursorStateChange(boolean enabled) {}
    public Integer getTerminalCursorStyle() { return TerminalEmulator.DEFAULT_TERMINAL_CURSOR_STYLE; }
    public float onScale(float scale) {
        if (scale < 0.9f || scale > 1.1f) {
            font = Math.min(90, Math.max(14, font + (scale < 1 ? -2 : 2)));
            view.setTextSize(font);
            return 1;
        }
        return scale;
    }
    public void onSingleTapUp(MotionEvent e) {
        view.requestFocus();
        getSystemService(InputMethodManager.class).showSoftInput(view,0);
    }
    public boolean shouldBackButtonBeMappedToEscape() { return false; }
    public boolean shouldEnforceCharBasedInput() { return true; }
    public boolean shouldUseCtrlSpaceWorkaround() { return false; }
    public boolean isTerminalViewSelected() { return true; }
    public void copyModeChanged(boolean b) {}
    public boolean onKeyDown(int k, KeyEvent e, TerminalSession s) { return false; }
    public boolean onKeyUp(int k, KeyEvent e) { return false; }
    public boolean onLongPress(MotionEvent e) { return false; }
    public boolean readControlKey() { return false; }
    public boolean readAltKey() { return false; }
    public boolean readShiftKey() { return false; }
    public boolean readFnKey() { return false; }
    public boolean onCodePoint(int c, boolean ctrl, TerminalSession s) { return false; }
    public void onEmulatorSet() {}
    public void logError(String t,String m) { Log.e(t,m); }
    public void logWarn(String t,String m) { Log.w(t,m); }
    public void logInfo(String t,String m) { Log.i(t,m); }
    public void logDebug(String t,String m) { Log.d(t,m); }
    public void logVerbose(String t,String m) { Log.v(t,m); }
    public void logStackTraceWithMessage(String t,String m,Exception e) { Log.e(t,m,e); }
    public void logStackTrace(String t,Exception e) { Log.e(t,"terminal",e); }
}
