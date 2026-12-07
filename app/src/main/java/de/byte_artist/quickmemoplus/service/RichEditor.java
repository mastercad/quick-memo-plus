package de.byte_artist.quickmemoplus.service;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.util.AttributeSet;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebView;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

public class RichEditor extends jp.wasabeef.richeditor.RichEditor {
    private static final String EDITOR_URL = "file:///android_asset/editor.html";
    private static final String HTML_CALLBACK_PREFIX = "editor/";
    private String currentHtml = "";
    private Consumer<RichEditor> onRendererGone;
    private BiConsumer<Boolean, Boolean> onHistoryChanged;

    public RichEditor(Context context) {
        this(context, null);
    }

    public RichEditor(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public RichEditor(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        getSettings().setAllowFileAccess(false);
        getSettings().setSupportZoom(false);
        if (context.getPackageName().endsWith(".e2e")
                && (context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            setWebContentsDebuggingEnabled(true);
        }
        setOnTextChangeListener(this::onEditorChanged);
    }

    private void onEditorChanged(String value) {
        int offset = HTML_CALLBACK_PREFIX.length();
        if (value.startsWith(HTML_CALLBACK_PREFIX) && value.length() >= offset + 3
                && value.charAt(offset + 2) == '/') {
            currentHtml = value.substring(offset + 3);
            if (onHistoryChanged != null) {
                onHistoryChanged.accept(value.charAt(offset) == '1', value.charAt(offset + 1) == '1');
            }
        } else {
            currentHtml = value;
        }
    }

    public void setOnHistoryChanged(BiConsumer<Boolean, Boolean> listener) {
        onHistoryChanged = listener;
        listener.accept(false, false);
    }

    public void setOnRendererGone(Consumer<RichEditor> listener) {
        onRendererGone = listener;
    }

    @Override
    protected EditorWebViewClient createWebviewClient() {
        return new EditorWebViewClient() {
            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                if (onRendererGone == null) {
                    return false;
                }
                onRendererGone.accept(RichEditor.this);
                return true;
            }
        };
    }

    @Override
    public void insertImage(String url, String alt) {
        exec("javascript:RE.insertImage(" + JSONObject.quote(url) + ","
                + JSONObject.quote(alt) + ");");
    }

    @Override
    public void insertLink(String url, String title) {
        exec("javascript:RE.insertLink(" + JSONObject.quote(url) + ","
                + JSONObject.quote(title) + ");");
    }

    @Override
    public void setHtml(String html) {
        currentHtml = html == null ? "" : html;
        super.setHtml(html);
    }

    @Override
    public String getHtml() {
        return currentHtml;
    }

    public void readHtml(Consumer<String> callback) {
        if (!EDITOR_URL.equals(getUrl())) {
            callback.accept(currentHtml);
            return;
        }
        evaluateJavascript("window.RE ? RE.getHtml() : null", result -> {
            if (result != null) {
                try {
                    Object decoded = new JSONTokener(result).nextValue();
                    if (decoded instanceof String html) {
                        currentHtml = html;
                    }
                } catch (JSONException ignored) {
                    // Keep the last editor update if the renderer cannot return a snapshot.
                }
            }
            callback.accept(currentHtml);
        });
    }

    public void insertLine() {
        insertHTML("<hr />");
    }

    public void insertCheckbox() {
        insertHTML("<input type=\"checkbox\">");
    }

    private void insertHTML(String html) {
        exec("javascript:RE.insertHTML('" + html + "');");
    }
}
