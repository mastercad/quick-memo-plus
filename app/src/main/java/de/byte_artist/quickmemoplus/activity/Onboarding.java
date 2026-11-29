package de.byte_artist.quickmemoplus.activity;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;

import com.google.android.material.snackbar.Snackbar;

import de.byte_artist.quickmemoplus.R;

final class Onboarding {
    enum Hint {
        CREATE(R.string.onboarding_create, 8000),
        EDIT(R.string.onboarding_edit, 12000),
        REMOVE(R.string.onboarding_remove, 8000);

        final int message;
        final int duration;

        Hint(int message, int duration) {
            this.message = message;
            this.duration = duration;
        }
    }

    private final SharedPreferences preferences;
    private Snackbar active;

    Onboarding(Context context) {
        preferences = context.getSharedPreferences("onboarding", Context.MODE_PRIVATE);
    }

    void showOnce(View host, View anchor, Hint hint) {
        if (active != null || preferences.getBoolean(hint.name(), false)) {
            return;
        }

        Snackbar snackbar = Snackbar.make(host, hint.message, hint.duration)
                .setAnchorView(anchor)
                .setTextMaxLines(5)
                .setAction(R.string.onboarding_acknowledge, view -> {});
        snackbar.setAnchorViewLayoutListenerEnabled(true);
        snackbar.addCallback(new Snackbar.Callback() {
            @Override
            public void onShown(Snackbar shown) {
                if (active == shown) {
                    preferences.edit().putBoolean(hint.name(), true).apply();
                }
            }

            @Override
            public void onDismissed(Snackbar dismissed, int event) {
                if (active == dismissed) {
                    active = null;
                }
            }
        });
        active = snackbar;
        snackbar.show();
    }

    void dismiss() {
        if (active != null) {
            active.dismiss();
            active = null;
        }
    }
}
