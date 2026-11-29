package de.byte_artist.quickmemoplus.service;

import android.content.Context;
import android.util.AttributeSet;

import org.json.JSONException;
import org.json.JSONTokener;

import java.util.function.Consumer;

public class RichEditor extends jp.wasabeef.richeditor.RichEditor {
    private static final String EDITOR_URL = "file:///android_asset/editor.html";
    private static final String HTML_CALLBACK_PREFIX = "editor/";
    private String currentHtml = "";

    public RichEditor(Context context) {
        this(context, null);
    }

    public RichEditor(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public RichEditor(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOnTextChangeListener(html -> currentHtml = html.startsWith(HTML_CALLBACK_PREFIX)
                ? html.substring(HTML_CALLBACK_PREFIX.length()) : html);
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

    private void insertHTML(String html) {
        exec("javascript:RE.insertHTML('" + html + "');");
    }
}
