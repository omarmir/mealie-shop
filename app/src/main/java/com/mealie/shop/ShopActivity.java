package com.mealie.shop;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.CancellationSignal;
import android.widget.Toast;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Display;
import android.view.accessibility.AccessibilityManager;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.ToggleButton;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ShopActivity extends Activity {
    private static final long POLL_INTERVAL_MS = 5_000;
    private boolean dark;
    private boolean purchasedExpanded;
    private boolean todayExpanded;
    private final CancellationSignal authentication = new CancellationSignal();
    private Runnable afterUnlock;
    private static final int UNLOCK = 42;
    private int paper;
    private int ink;
    private int accent;
    private int muted;
    private int surface;
    private int tint;
    private int line;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService pollWorker = Executors.newSingleThreadExecutor();
    private final Handler pollHandler = new Handler(Looper.getMainLooper());
    private final Runnable pollTask = this::poll;
    private SharedPreferences preferences;
    private LinearLayout root;
    private LinearLayout rows;
    private ScrollView scroll;
    private LinearLayout undoBar;
    private LocalDate renderedDay;
    private LocalDate lastSyncDay;
    private final Runnable hideUndo = this::dismissUndo;
    private TextView currentList;
    private ImageButton addIcon;
    private ImageButton connectionIcon;
    private LinearLayout toolbar;
    private boolean hidingToolbar;
    private TextView formStatus;
    private Mealie mealie;
    private JSONObject list;
    private boolean busy;
    private boolean polling;
    private String connectionError;
    private int pollGeneration;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        preferences = getSharedPreferences("mealie", MODE_PRIVATE);
        boolean systemDark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        dark = preferences.getBoolean("dark", systemDark);
        setKeepScreenOn(preferences.getBoolean("keepScreenOn", false));
        applyAppearance();
        build();
        preferences.edit().remove("token").apply();
        reconnect();
    }

    private boolean secure() {
        return getSystemService(KeyguardManager.class).isDeviceSecure();
    }

    private void reconnect() {
        if (preferences.contains("login") && secure()) {
            authenticate("Sign in to Mealie", () -> connect(preferences.getString("server", ""), null, null, false));
        } else {
            connection();
        }
    }

    private void authenticate(String title, Runnable success) {
        if (afterUnlock != null) return;
        afterUnlock = success;
        if (Build.VERSION.SDK_INT >= 30) {
            new BiometricPrompt.Builder(this).setTitle(title)
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG
                            | BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                    .build().authenticate(authentication, getMainExecutor(),
                            new BiometricPrompt.AuthenticationCallback() {
                                @Override
                                public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                                    unlocked(true);
                                }

                                @Override
                                public void onAuthenticationError(int code, CharSequence message) {
                                    unlocked(false);
                                }
                            });
        } else {
            Intent intent = getSystemService(KeyguardManager.class)
                    .createConfirmDeviceCredentialIntent(title, null);
            if (intent != null) startActivityForResult(intent, UNLOCK);
            else unlocked(false);
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == UNLOCK) unlocked(result == RESULT_OK);
    }

    private void unlocked(boolean ok) {
        Runnable action = afterUnlock;
        afterUnlock = null;
        if (action == null || isDestroyed()) return;
        if (ok) action.run();
        else Toast.makeText(this, "Device unlock cancelled. Use Connection to try again.", Toast.LENGTH_LONG).show();
    }

    private void applyAppearance() {
        paper = dark ? Color.BLACK : 0xfff7f8f4;
        surface = dark ? 0xff111113 : Color.WHITE;
        ink = dark ? 0xfff0f0f2 : 0xff20291f;
        muted = dark ? 0xffb1b1ba : 0xff526353;
        accent = dark ? 0xff7aa2f7 : 0xff25543c;
        tint = dark ? 0xff1c1c20 : 0xffe7efe5;
        line = dark ? 0xff35353d : 0xffdce5da;
        getWindow().setStatusBarColor(paper);
        getWindow().setNavigationBarColor(paper);
        getWindow().getDecorView().setSystemUiVisibility(dark ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    private void toggleAppearance() {
        if (busy) return;
        int scrollY = scroll.getScrollY();
        dark = !dark;
        preferences.edit().putBoolean("dark", dark).apply();
        applyAppearance();
        build();
        show(list);
        scroll.post(() -> {
            scroll.scrollTo(0, scrollY);
            resetToolbar();
        });
    }

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, dark
                ? android.R.style.Theme_Material_Dialog_Alert
                : android.R.style.Theme_Material_Light_Dialog_Alert);
    }

    private void setKeepScreenOn(boolean enabled) {
        if (enabled) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void build() {
        root = column();
        root.setBackgroundColor(paper);
        root.setPadding(dp(20), 0, dp(20), 0);
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                view.setPadding(dp(20) + bars.left, bars.top,
                        dp(20) + bars.right, bars.bottom);
                return insets;
            });
        }
        setContentView(root);

        FrameLayout viewport = new FrameLayout(this);
        root.addView(viewport, new LinearLayout.LayoutParams(-1, 0, 1));
        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        rows = column();
        rows.setPadding(0, dp(56), 0, dp(16));
        scroll.addView(rows);
        viewport.addView(scroll);

        toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setBackgroundColor(paper);
        toolbar.setClickable(true);
        toolbar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        viewport.addView(toolbar, new FrameLayout.LayoutParams(-1, dp(56)));

        currentList = button("Shopping lists  ▾", false, this::chooseList);
        currentList.setBackground(selectable(paper, 4));
        currentList.setPaddingRelative(0, 0, dp(8), 0);
        currentList.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        currentList.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        currentList.setAutoSizeTextTypeUniformWithConfiguration(14, 18, 1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
        currentList.setTextColor(ink);
        currentList.setSingleLine(true);
        currentList.setEllipsize(android.text.TextUtils.TruncateAt.END);
        toolbar.addView(currentList, new LinearLayout.LayoutParams(0, -1, 1));
        connectionIcon = icon(R.drawable.ic_connection, "Connection", this::showConnection);
        connectionIcon.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        setConnectionError(connectionError);
        toolbar.addView(connectionIcon);
        toolbar.addView(screenToggle(), new LinearLayout.LayoutParams(dp(48), dp(48)));
        toolbar.addView(icon(dark ? R.drawable.ic_sun : R.drawable.ic_moon,
                dark ? "Switch to light mode" : "Switch to dark mode", this::toggleAppearance));
        addIcon = icon(R.drawable.ic_add, "Add item", this::add);
        toolbar.addView(addIcon);
        hidingToolbar = false;
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            if (y <= 0) {
                resetToolbar();
            } else if (y < oldY && hidingToolbar) {
                hidingToolbar = false;
                toolbar.animate().translationY(0).setDuration(160).start();
            } else if (y > oldY) {
                hidingToolbar = true;
                toolbar.animate().cancel();
                float offset = toolbar.getTranslationY() - (y - oldY);
                toolbar.setTranslationY(Math.max(-toolbar.getHeight(), offset));
            }
        });

        undoBar = new LinearLayout(this);
        undoBar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bar = shape(dark ? 0xff25262b : 0xff20382e, 12);
        if (dark) bar.setStroke(dp(1), 0xff36373d);
        undoBar.setBackground(bar);
        undoBar.setElevation(dp(5));
        undoBar.setClickable(true);
        undoBar.setPaddingRelative(dp(16), dp(2), dp(4), dp(2));
        undoBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams undoSize = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        undoSize.bottomMargin = dp(12);
        viewport.addView(undoBar, undoSize);
    }

    private ToggleButton screenToggle() {
        ToggleButton toggle = new ToggleButton(this, null, android.R.attr.borderlessButtonStyle);
        toggle.setTextOn("");
        toggle.setTextOff("");
        toggle.setContentDescription("Keep screen on");
        toggle.setTooltipText("Keep screen on");
        toggle.setPadding(0, 0, 0, 0);
        toggle.setForeground(getDrawable(R.drawable.ic_keep_awake));
        toggle.setForegroundGravity(Gravity.CENTER);
        toggle.setForegroundTintList(ColorStateList.valueOf(accent));
        toggle.setBackground(selectable(paper, 24));
        toggle.setChecked(preferences.getBoolean("keepScreenOn", false));
        toggle.setOnCheckedChangeListener((button, enabled) -> {
            preferences.edit().putBoolean("keepScreenOn", enabled).apply();
            setKeepScreenOn(enabled);
        });
        return toggle;
    }

    private void resetToolbar() {
        hidingToolbar = false;
        toolbar.animate().cancel();
        toolbar.setTranslationY(0);
    }

    private ImageButton icon(int resource, String description, Runnable action) {
        ImageButton button = new ImageButton(this);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        button.setImageResource(resource);
        button.setContentDescription(description);
        button.setTooltipText(description);
        button.setColorFilter(accent);
        button.setBackground(selectable(paper, 24));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private void connection() {
        if (busy || afterUnlock != null) return;
        LinearLayout fields = column();
        fields.setPadding(dp(24), 0, dp(24), 0);
        EditText server = connectionField();
        server.setSingleLine(true);
        server.setHint("https://your-mealie-server");
        server.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        server.setText(preferences.getString("server", ""));
        EditText email = connectionField();
        email.setSingleLine(true);
        email.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        email.setHint("Mealie email");
        email.setAutofillHints(View.AUTOFILL_HINT_USERNAME);
        EditText password = connectionField();
        password.setSingleLine(true);
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setHint("Password");
        password.setAutofillHints(View.AUTOFILL_HINT_PASSWORD);
        for (EditText field : new EditText[]{server, email, password}) {
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, dp(52));
            size.bottomMargin = dp(10);
            fields.addView(field, size);
        }
        CheckBox remember = new CheckBox(this);
        remember.setTextColor(ink);
        boolean canSave = secure();
        remember.setText(canSave ? "Save login with device unlock" : "Set a screen lock to save your login");
        remember.setChecked(canSave);
        remember.setEnabled(canSave);
        fields.addView(remember);

        AlertDialog dialog = dialog().setTitle("Sign in to Mealie")
                .setMessage(BuildConfig.DEBUG ? "HTTP server addresses send credentials unencrypted."
                        : "Enter your Mealie server address and sign in with your account.")
                .setView(fields).setNegativeButton("Cancel", null)
                .setNeutralButton("Privacy", (view, which) -> showPrivacy())
                .setPositiveButton("Sign in", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
                    String username = email.getText().toString().trim();
                    String secret = password.getText().toString();
                    if (username.isEmpty()) {
                        email.setError("Enter your Mealie email");
                        return;
                    }
                    if (secret.isEmpty()) {
                        password.setError("Enter your password");
                        return;
                    }
                    String address = server.getText().toString().trim();
                    connect(address, username, secret, remember.isChecked());
                    password.getText().clear();
                    dialog.dismiss();
                }));
        if (preferences.contains("login") && canSave) {
            fields.addView(button("Use saved login", false, () -> {
                dialog.dismiss();
                reconnect();
            }));
        }
        showForm(dialog);
    }

    private void showPrivacy() {
        AlertDialog.Builder privacy = dialog().setTitle("Mealie Shop privacy policy")
                .setMessage(android.text.Html.fromHtml(readPrivacyPolicy(),
                        android.text.Html.FROM_HTML_MODE_COMPACT))
                .setPositiveButton("Close", null);
        if (preferences.contains("server")) {
            privacy.setNeutralButton("Clear saved connection", (dialog, which) -> {
                pollGeneration++;
                preferences.edit().remove("server").remove("login").remove("list")
                        .remove("checks").remove("purchaseDay").apply();
                forgetKey();
                setConnectionError(null);
                mealie = null;
                purchasedExpanded = false;
                show(null);
            });
        }
        privacy.show();
    }

    private String readPrivacyPolicy() {
        try (java.util.Scanner scanner = new java.util.Scanner(
                getResources().openRawResource(R.raw.privacy_policy), "UTF-8")) {
            return scanner.useDelimiter("\\A").next();
        }
    }

    private EditText connectionField() {
        EditText field = new EditText(this);
        field.setTextSize(16);
        field.setTextColor(ink);
        field.setHintTextColor(muted);
        field.setPadding(dp(14), 0, dp(14), 0);
        field.setBackground(shape(paper, 4));
        return field;
    }

    private void forgetKey() {
        worker.execute(() -> {
            try {
                SavedLogin.delete();
            } catch (Exception ignored) {
                // The encrypted login has already been removed.
            }
        });
    }

    private void saveLogin(String server, String email, String password) {
        run(() -> {
            try {
                String login = SavedLogin.encrypt(server, email, password);
                return () -> preferences.edit().putString("login", login).apply();
            } catch (Exception error) {
                throw new java.io.IOException("Login could not be saved. Sign in again next time.", error);
            }
        });
    }

    private void connect(String server, String email, String password, boolean remember) {
        run(() -> {
            Mealie candidate = email == null
                    ? SavedLogin.signIn(server, preferences.getString("login", ""))
                    : Mealie.signIn(server, email, password);
            JSONArray lists = candidate.lists();
            JSONObject selected = null;
            String savedId = preferences.getString("list", "");
            for (int i = 0; i < lists.length(); i++) {
                JSONObject summary = lists.getJSONObject(i);
                if (selected == null || savedId.equals(summary.getString("id"))) {
                    selected = summary;
                }
            }
            JSONObject loaded = selected == null ? null : candidate.list(selected.getString("id"));
            return () -> {
                if (email != null) {
                    preferences.edit().putString("server", server).remove("login").apply();
                    forgetKey();
                }
                mealie = candidate;
                setConnectionError(null);
                show(loaded);
                if (remember) authenticate("Save Mealie login", () -> saveLogin(server, email, password));
            };
        }, true);
    }

    private void chooseList() {
        if (mealie == null) {
            reconnect();
            return;
        }
        run(() -> {
            JSONArray lists = mealie.lists();
            String[] names = new String[lists.length()];
            String[] ids = new String[lists.length()];
            for (int i = 0; i < names.length; i++) {
                JSONObject summary = lists.getJSONObject(i);
                names[i] = summary.getString("name");
                ids[i] = summary.getString("id");
            }
            return () -> dialog().setTitle("Shopping lists")
                    .setItems(names, (dialog, index) -> open(ids[index]))
                    .setNeutralButton("New list", (dialog, which) -> newList())
                    .setNegativeButton("Cancel", null).show();
        });
    }

    private void newList() {
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setHint("List name");
        AlertDialog dialog = dialog().setTitle("New list")
                .setView(name).setNegativeButton("Cancel", null)
                .setPositiveButton("Create", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
                    String value = name.getText().toString().trim();
                    if (value.isEmpty()) {
                        name.setError("Enter a list name");
                        return;
                    }
                    dialog.dismiss();
                    run(() -> {
                        JSONObject created = mealie.createList(value);
                        return () -> show(created);
                    });
                }));
        dialog.show();
    }

    private void open(String id) {
        run(() -> {
            JSONObject loaded = mealie.list(id);
            return () -> show(loaded);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        pollHandler.post(pollTask);
    }

    @Override
    protected void onPause() {
        pollHandler.removeCallbacks(pollTask);
        pollGeneration++;
        super.onPause();
    }

    private boolean screenIsOn() {
        Display display = root.getDisplay();
        return display != null && display.getState() == Display.STATE_ON;
    }

    private void poll() {
        pollHandler.postDelayed(pollTask, POLL_INTERVAL_MS);
        if (list == null || busy || !screenIsOn()) return;
        if (!LocalDate.now().equals(renderedDay)) show(list);
        if (polling) return;

        polling = true;
        int generation = pollGeneration;
        Mealie client = mealie;
        String listId = list.optString("id");
        pollWorker.execute(() -> {
            JSONObject loaded = null;
            Exception failure = null;
            try {
                loaded = client.list(listId);
            } catch (Exception error) {
                failure = error;
            }
            JSONObject result = loaded;
            Exception error = failure;
            runOnUiThread(() -> {
                polling = false;
                if (generation != pollGeneration || !screenIsOn()) return;
                if (error instanceof Mealie.SessionExpired) {
                    expired();
                    return;
                }
                String detail = error == null ? null : syncErrorMessage(error);
                if (!Objects.equals(connectionError, detail)) setConnectionError(detail);
                if (result != null && (!LocalDate.now().equals(lastSyncDay)
                        || !result.toString().equals(list.toString()))) show(result);
            });
        });
    }

    private void expired() {
        // An open form may still reference the current list. Retry on the next focused poll.
        if (!hasWindowFocus()) {
            setConnectionError("Session expired. Sign in again from Connection.");
            showFormStatus("Session expired. Close this form to sign in again.");
            return;
        }
        mealie = null;
        show(null);
        Toast.makeText(this, "Session expired. Sign in again from Connection.", Toast.LENGTH_LONG).show();
        reconnect();
    }

    private void setConnectionError(String detail) {
        connectionError = detail;
        boolean failed = detail != null;
        int color = failed ? (dark ? 0xffffb4a9 : 0xff9b2720) : accent;
        connectionIcon.setColorFilter(color);
        connectionIcon.setContentDescription(failed ? "Connection error" : "Connection");
        connectionIcon.setBackground(selectable(
                failed ? (dark ? 0xff38211e : 0xfffbe5e1) : paper, 24));
    }

    private void showConnection() {
        if (connectionError == null) {
            connection();
            return;
        }
        dialog().setTitle("Connection error")
                .setMessage(connectionError)
                .setNeutralButton("Settings", (view, which) -> connection())
                .setPositiveButton("Close", null)
                .show();
    }

    private void add() {
        if (busy || list == null) return;
        LinearLayout fields = column();
        fields.setPadding(dp(24), dp(12), dp(24), dp(8));
        EditText name = itemField(fields, "Item name", InputType.TYPE_CLASS_TEXT);
        CatalogChoice food = new CatalogChoice(fields, "Choose food", "/api/foods", name);
        EditText quantity = itemField(fields, "Quantity", InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        CatalogChoice unit = new CatalogChoice(fields, "Unit", "/api/units", null);
        EditText note = itemField(fields, "Note", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        CatalogChoice label = new CatalogChoice(fields, "Label", "/api/groups/labels", null);
        formStatus = text("", 14, muted);
        formStatus.setVisibility(View.GONE);
        formStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        fields.addView(formStatus);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(fields);
        AlertDialog dialog = dialog().setTitle("Add item").setView(scroll)
                .setNegativeButton("Cancel", null).setPositiveButton("Add", null).create();
        dialog.setOnDismissListener(ignored -> formStatus = null);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
                    if (busy) return;
                    String itemName = name.getText().toString().trim();
                    if (food.id == null && itemName.isEmpty()) {
                        name.setError("Enter an item name or choose a food");
                        return;
                    }
                    double amount;
                    try {
                        String value = quantity.getText().toString().trim();
                        amount = value.isEmpty() ? 0 : Double.parseDouble(value.replace(',', '.'));
                        if (!Double.isFinite(amount) || amount < 0) throw new NumberFormatException();
                    } catch (NumberFormatException invalid) {
                        quantity.setError("Enter a valid quantity");
                        return;
                    }
                    String details = note.getText().toString().trim();
                    // Mealie stores custom item names and notes together in the note field.
                    String itemNote = food.id != null ? details
                            : details.isEmpty() ? itemName : itemName + " — " + details;
                    String listId = list.optString("id");
                    change(() -> mealie.add(listId, itemNote, amount, food.id, unit.id, label.id),
                            dialog::dismiss);
                }));
        showForm(dialog);
    }

    private void showForm(AlertDialog dialog) {
        dialog.show();
        dialog.getWindow().setBackgroundDrawable(shape(surface, 8));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(accent);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(muted);
    }

    private EditText itemField(LinearLayout fields, String hint, int inputType) {
        EditText field = connectionField();
        field.setSingleLine(true);
        field.setHint(hint);
        field.setInputType(inputType);
        addFormField(fields, field);
        return field;
    }

    private void addFormField(LinearLayout fields, View field) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, dp(48));
        size.bottomMargin = dp(8);
        fields.addView(field, size);
    }

    private final class CatalogChoice {
        private final Button button;
        private final String prompt;
        private final String path;
        private final EditText name;
        private String id;

        CatalogChoice(LinearLayout fields, String prompt, String path, EditText name) {
            this.prompt = prompt;
            this.path = path;
            this.name = name;
            button = button(prompt + "  ▾", false, this::open);
            button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            addFormField(fields, button);
        }

        private void open() {
            if (name == null) {
                options(null);
                return;
            }
            EditText search = connectionField();
            search.setSingleLine(true);
            search.setHint("Search foods");
            search.setText(name.getText().toString());
            dialog().setTitle("Choose food").setView(search).setNegativeButton("Cancel", null)
                    .setNeutralButton("Use custom item", (dialog, which) -> select(null))
                    .setPositiveButton("Search", (dialog, which) -> {
                        String query = search.getText().toString().trim();
                        if (!query.isEmpty()) options(query);
                        else open();
                    }).show();
        }

        private void options(String search) {
            loadChoices(path, search, items -> {
                String[] names = new String[items.length() + 1];
                names[0] = name == null ? "None" : "Use custom item";
                for (int i = 0; i < items.length(); i++) {
                    names[i + 1] = items.optJSONObject(i).optString("name");
                }
                dialog().setTitle(items.length() == 0 && search != null ? "No matching foods" : prompt)
                        .setItems(names, (dialog, index) ->
                                select(index == 0 ? null : items.optJSONObject(index - 1)))
                        .setNegativeButton("Cancel", null).show();
            });
        }

        private void select(JSONObject item) {
            id = item == null ? null : item.optString("id");
            button.setText((item == null ? prompt : item.optString("name")) + "  ▾");
            if (name != null) {
                if (item != null) name.setText(item.optString("name"));
                name.setEnabled(item == null);
            }
        }
    }

    private void loadChoices(String path, String search, Consumer<JSONArray> callback) {
        run(() -> {
            JSONArray items = mealie.catalog(path, search);
            return () -> callback.accept(items);
        });
    }

    private void change(Change mutation, Runnable saved) {
        String id = list.optString("id");
        run(() -> {
            mutation.apply();
            try {
                JSONObject loaded = mealie.list(id);
                return () -> {
                    saved.run();
                    show(loaded);
                };
            } catch (Exception error) {
                // The write succeeded even if the subsequent refresh failed.
                runOnUiThread(() -> {
                    if (!isDestroyed()) saved.run();
                });
                throw error;
            }
        });
    }

    private void show(JSONObject loaded) {
        if (list != loaded) setConnectionError(null);
        if (list == null || loaded == null || !list.optString("id").equals(loaded.optString("id"))) {
            scroll.scrollTo(0, 0);
            dismissUndo();
            todayExpanded = false;
            purchasedExpanded = false;
        }
        JSONObject previousList = list;
        list = loaded;
        rows.removeAllViews();
        addIcon.setEnabled(list != null);
        addIcon.setAlpha(list == null ? 0.45f : 1f);
        if (list == null) {
            currentList.setText("Shopping lists  ▾");
            currentList.setTooltipText(null);
            rows.addView(text("Choose a list or create one to start shopping.", 14, muted));
            return;
        }
        preferences.edit().putString("list", list.optString("id")).apply();
        currentList.setText(list.optString("name") + "  ▾");
        JSONArray items = list.optJSONArray("listItems");
        ArrayList<JSONObject> sorted = new ArrayList<>();
        if (items != null) {
            for (int i = 0; i < items.length(); i++) sorted.add(items.optJSONObject(i));
        }
        sorted.sort(Comparator.comparingInt(item -> item.optInt("position")));
        ArrayList<JSONObject> active = new ArrayList<>();
        ArrayList<JSONObject> today = new ArrayList<>();
        ArrayList<JSONObject> previous = new ArrayList<>();
        LocalDate day = LocalDate.now();
        Set<String> checked = checkedOn(day);
        if (loaded != previousList) {
            Set<String> synced = PurchaseHistory.reconcile(checked,
                    day.equals(lastSyncDay) ? previousList : null, loaded);
            lastSyncDay = day;
            if (!synced.equals(checked)) saveChecks(day, synced);
            checked = synced;
        }
        renderedDay = day;
        for (JSONObject item : sorted) {
            if (!item.optBoolean("checked")) {
                active.add(item);
            } else if (checked.contains(item.optString("id"))) {
                today.add(item);
            } else {
                previous.add(item);
            }
        }
        renderCategories(active);
        purchaseSection("Purchased today", today, todayExpanded, () -> todayExpanded = !todayExpanded);
        purchaseSection("Previously purchased", previous, purchasedExpanded,
                () -> purchasedExpanded = !purchasedExpanded);
        int remaining = active.size();
        if (sorted.isEmpty()) rows.addView(text("This list is empty.", 14, muted));
        currentList.setTooltipText(remaining + (remaining == 1 ? " item to get" : " items to get"));
    }

    private void purchaseSection(String title, ArrayList<JSONObject> items, boolean expanded, Runnable toggle) {
        if (items.isEmpty()) return;
        Button section = button(title + " (" + items.size() + ")  " + (expanded ? "▴" : "▾"), false, () -> {
            toggle.run();
            show(list);
        });
        section.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.topMargin = dp(12);
        rows.addView(section, size);
        if (expanded) renderCategories(items);
    }

    private void saveChecks(LocalDate day, Set<String> ids) {
        preferences.edit().putString("purchaseDay", day.toString()).putStringSet("checks", ids).apply();
    }

    private Set<String> checkedOn(LocalDate day) {
        return day.toString().equals(preferences.getString("purchaseDay", ""))
                ? new HashSet<>(preferences.getStringSet("checks", java.util.Collections.emptySet()))
                : new HashSet<>();
    }

    private void check(String id, String name, boolean checked) {
        change(() -> mealie.check(id, checked), () -> {
            LocalDate day = LocalDate.now();
            Set<String> ids = checkedOn(day);
            if (checked) ids.add(id);
            else ids.remove(id);
            saveChecks(day, ids);
            dismissUndo();
            if (!checked) return;
            TextView notice = text("Checked off " + name, 15, 0xfff5f6f6);
            notice.setSingleLine();
            notice.setEllipsize(android.text.TextUtils.TruncateAt.END);
            notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            undoBar.addView(notice, new LinearLayout.LayoutParams(0, -2, 1));
            Button undo = button("Undo", false, () -> check(id, name, false));
            undo.setTextColor(dark ? 0xffa8c5ff : 0xffaff1c5);
            undo.setBackground(selectable(Color.TRANSPARENT, 10));
            undoBar.addView(undo);
            undoBar.setTranslationY(dp(12));
            undoBar.setAlpha(0f);
            undoBar.setVisibility(View.VISIBLE);
            undoBar.animate().translationY(0).alpha(1f).setDuration(160).start();
            // Let the final row scroll clear of the floating action.
            rows.setPadding(0, dp(56), 0, dp(80));
            int timeout = 8000;
            if (Build.VERSION.SDK_INT >= 29) {
                AccessibilityManager manager = getSystemService(AccessibilityManager.class);
                timeout = manager.getRecommendedTimeoutMillis(timeout,
                        AccessibilityManager.FLAG_CONTENT_TEXT
                        | AccessibilityManager.FLAG_CONTENT_CONTROLS);
            }
            pollHandler.postDelayed(hideUndo, timeout);
        });
    }

    private void dismissUndo() {
        pollHandler.removeCallbacks(hideUndo);
        undoBar.animate().cancel();
        rows.setPadding(0, dp(56), 0, dp(16));
        undoBar.removeAllViews();
        undoBar.setVisibility(View.GONE);
    }

    private void renderCategories(ArrayList<JSONObject> items) {
        Map<String, JSONObject> labels = new HashMap<>();
        Map<String, Integer> positions = new HashMap<>();
        JSONArray settings = list.optJSONArray("labelSettings");
        if (settings != null) {
            for (int i = 0; i < settings.length(); i++) {
                JSONObject setting = settings.optJSONObject(i);
                String id = setting.optString("labelId");
                positions.put(id, setting.optInt("position"));
                JSONObject label = setting.optJSONObject("label");
                if (label != null) labels.put(id, label);
            }
        }
        Map<String, ArrayList<JSONObject>> groups = new LinkedHashMap<>();
        for (JSONObject item : items) {
            JSONObject food = item.optJSONObject("food");
            JSONObject label = item.optJSONObject("label");
            String id = item.isNull("labelId") ? "" : item.optString("labelId");
            if (label == null && id.isEmpty() && food != null) label = food.optJSONObject("label");
            if (label != null) {
                id = label.optString("id", id);
                labels.put(id, label);
            }
            groups.computeIfAbsent(id, key -> new ArrayList<>()).add(item);
        }
        ArrayList<String> order = new ArrayList<>(groups.keySet());
        order.sort(Comparator.comparing(String::isEmpty)
                .thenComparingInt(id -> positions.getOrDefault(id, Integer.MAX_VALUE)));
        for (String id : order) {
            JSONObject label = labels.get(id);
            if (label != null) {
                categoryHeading(label.optString("name", "Category"), categoryColor(label));
            } else if (order.size() > 1) {
                categoryHeading("Uncategorized", line);
            }
            for (JSONObject item : groups.get(id)) itemRow(item);
        }
    }

    private int categoryColor(JSONObject label) {
        String color = label.optString("color", "");
        if (color.matches("#[0-9a-fA-F]{3}")) {
            char r = color.charAt(1), g = color.charAt(2), b = color.charAt(3);
            color = new String(new char[]{'#', r, r, g, g, b, b});
        }
        try {
            return Color.parseColor(color);
        } catch (IllegalArgumentException ignored) {
            return line;
        }
    }

    private void categoryHeading(String name, int color) {
        int background = Color.rgb(Color.red(color), Color.green(color), Color.blue(color));
        TextView heading = text(name, 15, Color.luminance(background) > 0.179
                ? Color.BLACK : Color.WHITE);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heading.setPadding(dp(14), dp(10), dp(14), dp(10));
        heading.setBackground(shape(background, 4));
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.topMargin = dp(8);
        size.bottomMargin = dp(5);
        rows.addView(heading, size);
    }

    private void itemRow(JSONObject item) {
        String id = item.optString("id");
        String display = item.optString("display", "").trim();
        if (display.isEmpty() && !item.isNull("note")) display = item.optString("note").trim();
        if (display.isEmpty()) display = "Shopping item";
        String name = display;
        boolean checked = item.optBoolean("checked");
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(shape(surface, 4));
        row.setPadding(dp(10), dp(2), dp(5), dp(2));
        CheckBox toggle = new CheckBox(this);
        toggle.setText(name);
        toggle.setTextSize(16);
        toggle.setPadding(dp(7), dp(4), dp(4), dp(4));
        toggle.setTextColor(checked ? muted : ink);
        toggle.setMinHeight(dp(54));
        toggle.setButtonTintList(ColorStateList.valueOf(accent));
        toggle.setChecked(checked);
        if (checked) toggle.setPaintFlags(toggle.getPaintFlags() | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
        toggle.setOnClickListener(view -> {
            toggle.setChecked(checked);
            if (!busy) check(id, name, !checked);
        });
        row.addView(toggle, new LinearLayout.LayoutParams(0, -2, 1));
        Button remove = button("×", false, () -> {
            if (busy) return;
            dialog().setTitle("Remove item?")
                    .setMessage(name).setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove", (dialog, which) ->
                            change(() -> mealie.delete(id), () -> {})).show();
        });
        remove.setTextSize(22);
        remove.setBackground(selectable(surface, 4));
        remove.setPadding(0, 0, 0, 0);
        remove.setContentDescription("Remove " + name);
        row.addView(remove, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout.LayoutParams rowSize = new LinearLayout.LayoutParams(-1, -2);
        rowSize.bottomMargin = dp(5);
        rows.addView(row, rowSize);
    }

    private void run(Work work) {
        run(work, false);
    }

    private void run(Work work, boolean connecting) {
        if (busy) return;
        // Discard any poll that started before this user action.
        pollGeneration++;
        busy = true;
        connectionIcon.setAlpha(0.5f);
        showFormStatus("Syncing with Mealie…");
        worker.execute(() -> {
            try {
                Runnable finish = work.apply();
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    connectionIcon.setAlpha(1f);
                    showFormStatus("");
                    finish.run();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    connectionIcon.setAlpha(1f);
                    if (!connecting && error instanceof Mealie.SessionExpired) {
                        expired();
                        return;
                    }
                    String message = syncErrorMessage(error);
                    if (connecting) setConnectionError(message);
                    else if (formStatus == null) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                    showFormStatus(message);
                });
            }
        });
    }

    private String syncErrorMessage(Exception error) {
        if (!(error instanceof java.io.IOException)) return "Could not read the Mealie response.";
        String detail = error.getMessage();
        return detail == null || detail.isEmpty() ? "Could not sync with Mealie." : "Could not sync. " + detail;
    }

    private void showFormStatus(String message) {
        if (formStatus == null) return;
        formStatus.setText(message);
        formStatus.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private Button button(String label, boolean primary, Runnable action) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setTextColor(primary ? (dark ? paper : Color.WHITE) : accent);
        button.setTextSize(14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(14), 0, dp(14), 0);
        button.setBackground(selectable(primary ? accent : tint, 4));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private RippleDrawable selectable(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x3325533c), shape(color, radius), null);
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        pollHandler.removeCallbacks(hideUndo);
        afterUnlock = null;
        authentication.cancel();
        pollWorker.shutdownNow();
        worker.shutdown();
        super.onDestroy();
    }

    private interface Work {
        Runnable apply() throws Exception;
    }

    private interface Change {
        void apply() throws Exception;
    }
}
