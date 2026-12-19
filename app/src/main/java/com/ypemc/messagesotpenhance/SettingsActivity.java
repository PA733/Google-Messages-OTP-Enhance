package com.ypemc.messagesotpenhance;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.UserHandle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.libxposed.service.XposedService;

public final class SettingsActivity extends Activity {
    private ModuleApp app;
    private LinearLayout options;
    private SharedPreferences prefs;
    private String selection;
    private PluginClient pending;
    private String pendingId;
    private int primary, secondary, accent, selected, card;
    private boolean checking = true;
    private boolean messagesScope, asiScope, asiPresent, asiSupported, notifications;
    private final Runnable finishCheck = () -> { checking = false; refresh(); };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        app = (ModuleApp) getApplication();
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        primary = dark ? 0xffedf5f1 : 0xff142722;
        secondary = dark ? 0xffbccbc5 : 0xff485c56;
        accent = dark ? 0xff84dac5 : 0xff006b59;
        selected = dark ? 0xff173f37 : 0xffd7f5eb;
        card = dark ? 0xff1c2623 : Color.WHITE;

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        getWindow().setDecorFitsSystemWindows(false);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            int gutter = Math.max(dp(20), (getResources().getDisplayMetrics().widthPixels - dp(560)) / 2);
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(gutter + safe.left, dp(28) + safe.top, gutter + safe.right, dp(16) + safe.bottom);
            return insets;
        });
        LinearLayout column = vertical();
        scroll.addView(column, new ScrollView.LayoutParams(-1, -2));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_module);
        column.addView(icon, dp(48), dp(48));
        TextView title = text(R.string.title, 31, primary);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setAccessibilityHeading(true);
        add(column, title, 14);
        add(column, text(R.string.intro, 16, secondary), 8);
        options = vertical();
        add(column, options, 0);
        add(column, text(R.string.privacy, 14, secondary), 18);
        Button about = new Button(this, null, android.R.attr.borderlessButtonStyle);
        about.setText(R.string.credits);
        about.setTextColor(accent);
        about.setAllCaps(false);
        about.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(R.string.credits).setMessage(R.string.about)
                .setPositiveButton(android.R.string.ok, null).show());
        LinearLayout.LayoutParams footer = new LinearLayout.LayoutParams(-2, -2);
        footer.topMargin = dp(8);
        column.addView(about, footer);
        setContentView(scroll);
    }

    @Override protected void onStart() {
        super.onStart();
        app.changed = this::refresh;
        options.postDelayed(finishCheck, 1500);
        refresh();
    }

    @Override protected void onStop() {
        app.changed = null;
        options.removeCallbacks(finishCheck);
        if (pending != null) pending.cancel();
        pending = null;
        pendingId = null;
        super.onStop();
    }

    private void refresh() {
        prefs = null;
        selection = Engines.DEFAULT;
        messagesScope = asiScope = notifications = false;
        asiPresent = asiSupported = false;
        try {
            long version = getPackageManager().getPackageInfo(AsiModel.PACKAGE, 0).getLongVersionCode();
            asiPresent = true;
            asiSupported = Build.VERSION.SDK_INT == 37 && version == AsiModel.VERSION
                    && Process.myUserHandle().equals(UserHandle.getUserHandleForUid(0));
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            // Devices without ASI keep the original settings page.
        }
        XposedService service = app.service;
        if (service != null) {
            checking = false;
            try {
                List<String> scope = service.getScope();
                messagesScope = scope.contains(GrammarLocator.PACKAGE);
                asiScope = scope.contains(PccProtocol.SYSTEM_SCOPE)
                        || scope.contains(PccProtocol.LEGACY_SYSTEM_SCOPE);
                if (messagesScope || (asiScope && asiSupported)) {
                    prefs = service.getRemotePreferences(Engines.GROUP);
                    selection = prefs.getString(Engines.KEY, Engines.DEFAULT);
                    notifications = Boolean.TRUE.equals(prefs.getAll().get(Engines.NOTIFICATIONS));
                }
            } catch (RuntimeException ignored) {
                prefs = null;
            }
        }
        render();
    }

    private void render() {
        options.removeAllViews();
        boolean connected = messagesScope && prefs != null;
        boolean onlyNotifications = !messagesScope && asiScope && prefs != null;
        int state = connected ? R.string.connected : checking ? R.string.connecting
                : onlyNotifications ? R.string.notifications_only : R.string.missing;
        TextView status = text(state, 14, connected ? accent : secondary);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(options, status, 12);
        if (asiPresent || asiScope) notificationOption();
        section(R.string.built_in);
        option(getString(R.string.twofhey), getString(onlyNotifications
                        ? R.string.notification_twofhey : R.string.twofhey_desc),
                Engines.DEFAULT.equals(selection), () -> save(Engines.DEFAULT), true);
        option(getString(onlyNotifications ? R.string.system_only : R.string.native_name),
                onlyNotifications ? "" : getString(R.string.native_desc),
                Engines.NATIVE.equals(selection), () -> save(Engines.NATIVE), false);
        section(R.string.plugins);
        Set<String> seen = new HashSet<>();
        String active = Engines.component(selection);
        Intent query = new Intent(PluginRules.ACTION);
        for (ResolveInfo item : getPackageManager().queryIntentServices(query, 0)) {
            ServiceInfo info = item.serviceInfo;
            if (info == null || !info.exported || !info.enabled || !info.applicationInfo.enabled) continue;
            String id = new ComponentName(info.packageName, info.name).flattenToString();
            if (!seen.add(id)) continue;
            String label = item.loadLabel(getPackageManager()).toString().replaceAll("[\\p{C}]", " ").trim();
            if (label.length() > 64) label = label.substring(0, 64);
            CharSequence description = info.descriptionRes == 0 ? null
                    : getPackageManager().getText(info.packageName, info.descriptionRes, info.applicationInfo);
            String caption = id.equals(pendingId) ? getString(R.string.loading)
                    : description == null ? info.packageName : description.toString();
            option(label, caption.length() > 200 ? caption.substring(0, 200) : caption,
                    id.equals(active), () -> load(info, id), false);
        }
        if (!active.isEmpty() && !seen.contains(active)) {
            option(getString(R.string.snapshot), getString(R.string.snapshot_hint), true, null, false);
        } else if (seen.isEmpty()) {
            add(options, text(R.string.empty, 15, secondary), 8);
        }
    }

    private void notificationOption() {
        Switch toggle = new Switch(this);
        boolean available = asiSupported && prefs != null && asiScope && !Engines.NATIVE.equals(selection);
        toggle.setText(R.string.notifications);
        toggle.setTextColor(available ? primary : secondary);
        toggle.setTextSize(16);
        toggle.setTypeface(Typeface.DEFAULT_BOLD);
        toggle.setSwitchPadding(dp(12));
        toggle.setMinHeight(dp(48));
        int[][] states = {{-android.R.attr.state_enabled}, {android.R.attr.state_checked}, {}};
        toggle.setThumbTintList(new ColorStateList(states, new int[]{
                (secondary & 0xffffff) | 0x99000000, accent, secondary}));
        toggle.setTrackTintList(new ColorStateList(states, new int[]{
                (secondary & 0xffffff) | 0x33000000, (accent & 0xffffff) | 0x66000000,
                (secondary & 0xffffff) | 0x44000000}));
        toggle.setChecked(available && notifications);
        toggle.setEnabled(available && pending == null);
        toggle.setOnCheckedChangeListener((button, next) -> {
            boolean saved = false;
            try {
                saved = prefs != null && prefs.edit().putBoolean(Engines.NOTIFICATIONS, next).commit();
            } catch (RuntimeException ignored) {
                // Use the last confirmed state if the service disconnected.
            }
            if (saved) notifications = next;
            else {
                render();
                Toast.makeText(this, R.string.write_error, Toast.LENGTH_LONG).show();
            }
        });
        add(options, toggle, 14);
        int hint = !asiSupported ? R.string.notification_unsupported
                : checking ? R.string.connecting
                : !asiScope ? R.string.notification_setup
                : Engines.NATIVE.equals(selection) ? R.string.notification_native
                : R.string.notification_detail;
        add(options, text(hint, 14, secondary), 0);
    }

    private void load(ServiceInfo info, String id) {
        pendingId = id;
        pending = new PluginClient(this, info);
        render();
        pending.fetch(value -> {
            pending = null;
            pendingId = null;
            if (value == null) {
                Toast.makeText(this, R.string.failed, Toast.LENGTH_LONG).show();
                refresh();
            } else {
                save(value);
            }
        });
    }

    private void save(String update) {
        if (prefs == null) return;
        boolean saved = false;
        try {
            saved = prefs.edit().putString(Engines.KEY, update).commit();
        } catch (RuntimeException ignored) {
            // The remote service may have disconnected between display and selection.
        }
        if (saved) selection = update;
        else Toast.makeText(this, R.string.write_error, Toast.LENGTH_LONG).show();
        render();
    }

    private void section(int title) {
        TextView heading = text(title, 14, accent);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setAccessibilityHeading(true);
        add(options, heading, 24);
    }

    private void option(String name, String detail, boolean checked, Runnable action, boolean standard) {
        RadioButton button = new RadioButton(this);
        String heading = standard ? name + "  ·  " + getString(R.string.default_label) : name;
        SpannableString lines = new SpannableString(detail.isEmpty() ? heading : heading + "\n" + detail);
        lines.setSpan(new StyleSpan(Typeface.BOLD), 0, name.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (standard) {
            lines.setSpan(new RelativeSizeSpan(0.82f), name.length(), heading.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            lines.setSpan(new ForegroundColorSpan(accent), name.length(), heading.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (!detail.isEmpty()) {
            lines.setSpan(new RelativeSizeSpan(0.84f), heading.length()+1, lines.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            lines.setSpan(new ForegroundColorSpan(secondary), heading.length()+1, lines.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        button.setTextSize(17);
        button.setTextColor(primary);
        button.setText(lines);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setChecked(checked);
        button.setMinHeight(dp(74));
        button.setPaddingRelative(dp(10), dp(16), dp(16), dp(16));
        button.setLineSpacing(dp(3), 1f);
        button.setButtonTintList(ColorStateList.valueOf(checked ? accent : secondary));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(checked ? selected : card);
        bg.setCornerRadius(dp(20));
        if (checked) bg.setStroke(dp(1), accent);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2017907b), bg, null));
        button.setEnabled(prefs != null && pending == null && action != null);
        if (action != null) button.setOnClickListener(v -> action.run());
        add(options, button, 9);
    }

    private TextView text(int resource, int sp, int color) {
        TextView text = new TextView(this);
        text.setText(resource);
        text.setTextSize(sp);
        text.setLineSpacing(dp(2), 1f);
        text.setTextColor(color);
        return text;
    }

    private LinearLayout vertical() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void add(ViewGroup layout, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        layout.addView(child, params);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
