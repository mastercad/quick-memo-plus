package de.byte_artist.quickmemoplus.activity;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.app.Activity;
import android.content.Intent;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.activity.OnBackPressedCallback;
import androidx.core.content.IntentCompat;
import androidx.core.os.BundleCompat;
import androidx.core.view.MenuCompat;
import androidx.appcompat.widget.PopupMenu;
import androidx.appcompat.widget.TooltipCompat;
import androidx.appcompat.widget.Toolbar;
import androidx.lifecycle.Lifecycle;

import android.os.Bundle;
import android.text.Html;
import android.util.Log;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.rarepebble.colorpicker.ColorPickerView;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import de.byte_artist.quickmemoplus.R;
import de.byte_artist.quickmemoplus.db.MemoDbModel;
import de.byte_artist.quickmemoplus.db.MemoGroupDbModel;
import de.byte_artist.quickmemoplus.entity.MemoEntity;
import de.byte_artist.quickmemoplus.entity.MemoGroupEntity;
import de.byte_artist.quickmemoplus.service.RichEditor;

public class MemoActivity extends AppCompatActivity {

    static final String MEMO_ID = "memoId";
    private static final int INIT_COLOR_VALUE = 99999999;
    private static final Pattern STANDALONE_CONTENT = Pattern.compile("<(?:img|hr|input)\\b",
            Pattern.CASE_INSENSITIVE);
    private MemoEntity memoEntity = null;
    private boolean memoSaved;
    private boolean closingEditor;
    private boolean rendererRecovered;
    private Onboarding onboarding;
    private int fontColor = -16777216;
    private int backgroundColor = -1;
    private int currentTextColor = INIT_COLOR_VALUE;
    private int currentTextBackgroundColor = INIT_COLOR_VALUE;
    private RichEditor mEditor;
    private Dialog foregroundColorPickerDialog;
    private Dialog backgroundColorPickerDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        onboarding = new Onboarding(this);

        try {
            setContentView(R.layout.activity_memo);
            SystemBarInsets.apply(getWindow(), findViewById(R.id.memo_activity_linear_layout));
            memoEntity = loadMemo(savedInstanceState);
            if (memoEntity == null) {
                finish();
                return;
            }
            if (savedInstanceState != null && savedInstanceState.getBoolean("memoSaved")) {
                reportSavedMemo();
            }
            this.initRichEditor();
            Toolbar toolbar = findViewById(R.id.editor_toolbar);
            toolbar.setNavigationOnClickListener(view -> finishEditing());
            findViewById(R.id.action_more_formatting).setOnClickListener(view -> showFormattingMenu(view, -1));
            getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
                @Override
                public void handleOnBackPressed() {
                    finishEditing();
                }
            });
        } catch (Exception exception) {
            Log.e("MemoActivity:", exception.getMessage(), exception);
        }
    }

    private MemoEntity loadMemo(Bundle state) {
        long memoId = state == null ? getIntent().getLongExtra(MEMO_ID, 0) : state.getLong(MEMO_ID);
        if (memoId != 0) {
            return new MemoDbModel(this).findById(memoId);
        }
        // Android can restore a task created by a build that stored the note as a Parcelable.
        MemoEntity previousMemo = state == null
                ? IntentCompat.getParcelableExtra(getIntent(), "memoEntity", MemoEntity.class)
                : BundleCompat.getParcelable(state, "memoEntity", MemoEntity.class);
        return previousMemo == null ? new MemoEntity() : previousMemo;
    }

    private void finishEditing() {
        if (closingEditor || mEditor == null) {
            return;
        }
        closingEditor = true;
        RichEditor editor = mEditor;
        editor.readHtml(html -> {
            if (!isDestroyed() && mEditor == editor) {
                manageTextChanges(html);
                finish();
            }
        });
    }

    private static final int[] FORMATTING_CATEGORIES = {
            R.string.formatting_text, R.string.formatting_headings,
            R.string.formatting_paragraph, R.string.formatting_insert
    };
    private static final int[][] FORMATTING_ACTIONS = {
            {R.id.action_underline, R.id.action_strikethrough, R.id.action_txt_color,
                    R.id.action_bg_color, R.id.action_subscript, R.id.action_superscript,
                    R.id.action_remove_format},
            {R.id.action_heading1, R.id.action_heading2, R.id.action_heading3,
                    R.id.action_heading4, R.id.action_heading5, R.id.action_heading6},
            {R.id.action_align_left, R.id.action_align_center, R.id.action_align_right,
                    R.id.action_indent, R.id.action_outdent},
            {R.id.action_insert_numbers, R.id.action_line, R.id.action_blockquote,
                    R.id.action_insert_image, R.id.action_insert_link}
    };

    private void showFormattingMenu(View anchor, int category) {
        PopupMenu popup = new PopupMenu(this, anchor);
        Menu menu = popup.getMenu();
        if (category < 0) {
            for (int index = 0; index < FORMATTING_CATEGORIES.length; index++) {
                menu.add(Menu.NONE, index, Menu.NONE, FORMATTING_CATEGORIES[index]);
            }
        } else {
            Drawable backArrow = AppCompatResources.getDrawable(this, R.drawable.ic_arrow_back);
            if (backArrow != null) {
                backArrow = backArrow.mutate();
                backArrow.setTint(getColor(R.color.colorPrimary));
            }
            menu.add(1, R.string.formatting_back, 0, R.string.formatting_back).setIcon(backArrow);
            popup.setForceShowIcon(true);
            MenuCompat.setGroupDividerEnabled(menu, true);
            for (int action : FORMATTING_ACTIONS[category]) {
                menu.add(2, action, 1, findViewById(action).getContentDescription());
            }
            if (FORMATTING_CATEGORIES[category] == R.string.formatting_insert) {
                menu.add(2, R.string.insert_checkbox, 1, R.string.insert_checkbox);
            }
        }
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (category < 0 || id == R.string.formatting_back) {
                popup.dismiss();
                showFormattingMenu(anchor, category < 0 ? id : -1);
            } else if (id == R.string.insert_checkbox) {
                mEditor.insertCheckbox();
            } else {
                findViewById(id).performClick();
            }
            return true;
        });
        popup.show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        View content = findViewById(R.id.memo_activity_linear_layout);
        if (content != null && mEditor != null) {
            content.post(() -> {
                if (getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) {
                    onboarding.showOnce(content, findViewById(R.id.horizontalScrollView), Onboarding.Hint.EDIT);
                }
            });
        }
    }

    private void initRichEditor() {

        mEditor = findViewById(R.id.editor);
        mEditor.setOnRendererGone(this::recoverEditor);
        View undo = findViewById(R.id.action_undo);
        View redo = findViewById(R.id.action_redo);
        mEditor.setOnHistoryChanged((canUndo, canRedo) -> {
            setHistoryActionEnabled(undo, canUndo);
            setHistoryActionEnabled(redo, canRedo);
        });
        TooltipCompat.setTooltipText(findViewById(R.id.action_bold), getString(R.string.btn_set_text_bold));
        final MemoActivity self = this;

        mEditor.setEditorHeight(200);
        mEditor.setEditorFontSize(16);
        mEditor.setEditorFontColor(Color.WHITE);
        mEditor.setPadding(10, 10, 10, 10);

//        mEditor.loadUrl("file:///android_asset/editor.html");
//        mEditor.loadCSS("file:///android_asset/style.css");
        mEditor.loadCSS("file:///android_asset/normalize.css");

        mEditor.setOnDecorationChangeListener(new RichEditor.OnDecorationStateListener() {
            @Override
            public void onStateChangeListener(String text, List<RichEditor.Type> types) {
                Log.i("Memo Activity", "OnDecorationChangeListener : "+text);
            }
        });

        if (memoEntity != null) {
            mEditor.setHtml(memoEntity.getText());
        }

        findViewById(R.id.action_line).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.insertLine();
            }
        });

        findViewById(R.id.action_undo).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.undo();
            }
        });

        findViewById(R.id.action_redo).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.redo();
            }
        });

        findViewById(R.id.action_remove_format).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.removeFormat();
            }
        });

        findViewById(R.id.action_bold).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setBold();
            }
        });

        findViewById(R.id.action_italic).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setItalic();
            }
        });

        findViewById(R.id.action_subscript).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setSubscript();
            }
        });

        findViewById(R.id.action_superscript).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setSuperscript();
            }
        });

        findViewById(R.id.action_strikethrough).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setStrikeThrough();
            }
        });

        findViewById(R.id.action_underline).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setUnderline();
            }
        });

        findViewById(R.id.action_heading1).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setHeading(1);
            }
        });

        findViewById(R.id.action_heading2).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setHeading(2);
            }
        });

        findViewById(R.id.action_heading3).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setHeading(3);
            }
        });

        findViewById(R.id.action_heading4).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setHeading(4);
            }
        });

        findViewById(R.id.action_heading5).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setHeading(5);
            }
        });

        findViewById(R.id.action_heading6).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setHeading(6);
            }
        });

        findViewById(R.id.action_txt_color).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                foregroundColorPickerDialog = new Dialog(self);
                foregroundColorPickerDialog.setContentView(R.layout.color_picker);

                final ColorPickerView picker = foregroundColorPickerDialog.findViewById(R.id.colorPicker);
                picker.setColor(currentTextColor);

                foregroundColorPickerDialog.show();

                foregroundColorPickerDialog.findViewById(R.id.colorPickerBtnOk).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        fontColor = picker.getColor();
                        currentTextColor = fontColor;
                        foregroundColorPickerDialog.dismiss();
                        mEditor.setTextColor(currentTextColor);
                    }
                });

                foregroundColorPickerDialog.findViewById(R.id.colorPickerBtnCancel).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        foregroundColorPickerDialog.dismiss();
                    }
                });

            }
        });

        findViewById(R.id.action_bg_color).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                backgroundColorPickerDialog = new Dialog(self);
                backgroundColorPickerDialog.setContentView(R.layout.color_picker);

                final ColorPickerView picker = backgroundColorPickerDialog.findViewById(R.id.colorPicker);
                picker.setColor(currentTextBackgroundColor);

                backgroundColorPickerDialog.show();

                backgroundColorPickerDialog.findViewById(R.id.colorPickerBtnOk).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        backgroundColor = picker.getColor();
                        currentTextBackgroundColor = backgroundColor;
                        backgroundColorPickerDialog.dismiss();
                        mEditor.setTextBackgroundColor(currentTextBackgroundColor);
                    }
                });

                backgroundColorPickerDialog.findViewById(R.id.colorPickerBtnCancel).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        backgroundColorPickerDialog.dismiss();
                    }
                });

            }
        });

        findViewById(R.id.action_indent).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setIndent();
            }
        });

        findViewById(R.id.action_outdent).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setOutdent();
            }
        });

        findViewById(R.id.action_align_left).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setAlignLeft();
            }
        });

        findViewById(R.id.action_align_center).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setAlignCenter();
            }
        });

        findViewById(R.id.action_align_right).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setAlignRight();
            }
        });

        findViewById(R.id.action_blockquote).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setBlockquote();
            }
        });

        findViewById(R.id.action_insert_bullets).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setBullets();
            }
        });

        findViewById(R.id.action_insert_numbers).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mEditor.setNumbers();
            }
        });

        findViewById(R.id.action_insert_image).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final Dialog imageDialog = new Dialog(self);
                imageDialog.setContentView(R.layout.url_dialog);

                imageDialog.show();

                imageDialog.findViewById(R.id.btn_ok).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        TextView urlTextView = imageDialog.findViewById(R.id.edit_url);
                        TextView urlNameTextView = imageDialog.findViewById(R.id.edit_name);
                        mEditor.insertImage(urlTextView.getText().toString(), urlNameTextView.getText().toString());
                        imageDialog.dismiss();
                    }
                });

                imageDialog.findViewById(R.id.btn_cancel).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        imageDialog.dismiss();
                    }
                });
            }
        });

        findViewById(R.id.action_insert_link).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final Dialog imageDialog = new Dialog(self);
                imageDialog.setContentView(R.layout.url_dialog);

                imageDialog.show();

                imageDialog.findViewById(R.id.btn_ok).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        TextView urlTextView = imageDialog.findViewById(R.id.edit_url);
                        TextView urlNameTextView = imageDialog.findViewById(R.id.edit_name);
                        mEditor.insertLink(urlTextView.getText().toString(), urlNameTextView.getText().toString());
                        imageDialog.dismiss();
                    }
                });

                imageDialog.findViewById(R.id.btn_cancel).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        imageDialog.dismiss();
                    }
                });
            }
        });
        mEditor.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View view, boolean hasFocus) {
                Log.i("MemoActivity", "Focus Changed : "+hasFocus);
                }
            }
        );

/*
        mEditor.setOnTextChangeListener(new RichEditor.OnTextChangeListener() {
            @Override
            public void onTextChange(String text) {
                if (INIT_COLOR_VALUE != currentTextColor) {
                    mEditor.setTextColor(currentTextColor);
                    currentTextColor = INIT_COLOR_VALUE;
                }
                if (INIT_COLOR_VALUE != currentTextBackgroundColor) {
                    mEditor.setTextBackgroundColor(currentTextBackgroundColor);
                    currentTextBackgroundColor = INIT_COLOR_VALUE;
                }
                manageTextChanges(text);
            }
        });
*/
    }

    private void setHistoryActionEnabled(View action, boolean enabled) {
        action.setEnabled(enabled);
        action.setAlpha(enabled ? 1f : 0.38f);
    }

    private void recoverEditor(RichEditor failedEditor) {
        ViewGroup parent = (ViewGroup) failedEditor.getParent();
        int position = parent.indexOfChild(failedEditor);
        ViewGroup.LayoutParams layoutParams = failedEditor.getLayoutParams();
        String lastHtml = failedEditor.getHtml();
        parent.removeView(failedEditor);
        failedEditor.destroy();
        mEditor = null;

        manageTextChanges(lastHtml);
        if (closingEditor || rendererRecovered || isFinishing() || isDestroyed()) {
            finish();
            return;
        }

        rendererRecovered = true;
        RichEditor replacement = new RichEditor(this);
        replacement.setId(R.id.editor);
        replacement.setFocusableInTouchMode(true);
        parent.addView(replacement, position, layoutParams);
        initRichEditor();
    }

    private void manageTextChanges(String text) {
        if (memoEntity == null || text == null || Objects.equals(text, memoEntity.getText())) {
            return;
        }
        boolean isNew = memoEntity.getId() == 0;
        if (isNew && !STANDALONE_CONTENT.matcher(text).find()
                && Html.fromHtml(text, Html.FROM_HTML_MODE_LEGACY).toString()
                        .replace('\u00a0', ' ').trim().isEmpty()) {
            return;
        }

        memoEntity.setText(text);
        ensureMemoGroupIsSet(memoEntity);
        MemoDbModel memoDbModel = new MemoDbModel(this);
        if (isNew) {
            memoDbModel.insert(memoEntity);
        } else {
            memoDbModel.update(memoEntity);
        }
        reportSavedMemo();
    }

    private void reportSavedMemo() {
        memoSaved = true;
        setResult(Activity.RESULT_OK);
    }

    private void ensureMemoGroupIsSet(MemoEntity memoEntity) {
        if (null == memoEntity.getGroup()) {
            MemoGroupDbModel memoGroupDbModel = new MemoGroupDbModel(this);
            MemoGroupEntity memoGroupEntity = memoGroupDbModel.findMemoGroupById(1);

            memoEntity.setGroup(memoGroupEntity);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        if (mEditor != null) {
            manageTextChanges(mEditor.getHtml());
        }
        outState.putLong(MEMO_ID, memoEntity == null ? 0 : memoEntity.getId());
        outState.putBoolean("memoSaved", memoSaved);
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onPause() {
        if (mEditor != null && !closingEditor) {
            RichEditor editor = mEditor;
            editor.readHtml(html -> {
                if (!isDestroyed() && mEditor == editor && !closingEditor) {
                    manageTextChanges(html);
                }
            });
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        onboarding.dismiss();
        if (null != mEditor) {
            manageTextChanges(mEditor.getHtml());
        }
        super.onStop();
    }

    @Override
    public void onDestroy() {
        if (null != mEditor) {
            mEditor.destroy();
            mEditor = null;
        }
        super.onDestroy();
    }
}
