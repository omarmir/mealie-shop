package com.mealie.shop;

import android.app.Activity;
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
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Switch;

import org.json.JSONArray;
import org.json.JSONObject;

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
    private TextView currentList;
    private TextView status;
    private Button connectionButton;
    private EditText entry;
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
        String server = preferences.getString("server", "");
        String token = preferences.getString("token", "");
        if (token.isEmpty()) {
            connection();
        } else {
            connect(server, token, null);
        }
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
        String draft = entry.getText().toString();
        dark = !dark;
        preferences.edit().putBoolean("dark", dark).apply();
        applyAppearance();
        build();
        show(list);
        entry.setText(draft);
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
        root.setPadding(dp(20), dp(18), dp(20), 0);
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                view.setPadding(dp(20) + bars.left, dp(18) + bars.top,
                        dp(20) + bars.right, bars.bottom);
                return insets;
            });
        }
        setContentView(root);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = text("Mealie Shop", 16, accent);
        brand.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        connectionButton = button("Connection", false, this::showConnection);
        connectionButton.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        setConnectionError(connectionError);
        header.addView(connectionButton);
        Button appearance = button(dark ? "☀︎" : "☾", false, this::toggleAppearance);
        appearance.setContentDescription(dark ? "Switch to light mode" : "Switch to dark mode");
        LinearLayout.LayoutParams appearanceSize = new LinearLayout.LayoutParams(dp(48), dp(48));
        appearanceSize.leftMargin = dp(8);
        header.addView(appearance, appearanceSize);
        root.addView(header);

        LinearLayout navigation = new LinearLayout(this);
        navigation.setGravity(Gravity.CENTER_VERTICAL);
        currentList = button("Shopping lists  ▾", false, this::chooseList);
        currentList.setBackground(selectable(paper, 4));
        currentList.setPadding(0, 0, dp(8), 0);
        currentList.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        currentList.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        currentList.setTextSize(28);
        currentList.setTextColor(ink);
        currentList.setSingleLine(true);
        currentList.setEllipsize(android.text.TextUtils.TruncateAt.END);
        navigation.addView(currentList, new LinearLayout.LayoutParams(0, dp(60), 1));
        LinearLayout.LayoutParams navigationSize = new LinearLayout.LayoutParams(-1, -2);
        navigationSize.topMargin = dp(18);
        root.addView(navigation, navigationSize);

        status = text("", 14, muted);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(0, dp(4), 0, dp(16));
        root.addView(status);

        LinearLayout composer = new LinearLayout(this);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(dp(12), dp(5), dp(5), dp(5));
        GradientDrawable field = shape(surface, 6);
        field.setStroke(dp(1), line);
        composer.setBackground(field);
        entry = new EditText(this);
        entry.setSingleLine(true);
        entry.setTextSize(16);
        entry.setTextColor(ink);
        entry.setHintTextColor(muted);
        entry.setBackground(null);
        entry.setPadding(dp(4), 0, dp(8), 0);
        entry.setHint("Add an item");
        entry.setEnabled(false);
        entry.setImeOptions(EditorInfo.IME_ACTION_DONE);
        entry.setOnEditorActionListener((view, action, event) -> {
            if (action == EditorInfo.IME_ACTION_DONE) {
                add();
                return true;
            }
            return false;
        });
        composer.addView(entry, new LinearLayout.LayoutParams(0, dp(48), 1));
        composer.addView(button("Add", true, this::add));
        root.addView(composer);

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setPadding(0, dp(16), 0, dp(16));
        rows = column();
        scroll.addView(rows);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        Switch awake = new Switch(this);
        awake.setText("Keep screen on");
        awake.setTextColor(ink);
        awake.setTextSize(15);
        awake.setMinHeight(dp(48));
        awake.setChecked(preferences.getBoolean("keepScreenOn", false));
        int[][] switchStates = {{android.R.attr.state_checked}, {}};
        awake.setThumbTintList(new ColorStateList(switchStates, new int[]{accent, muted}));
        if (dark) {
            GradientDrawable track = shape(Color.WHITE, 8);
            track.setSize(dp(34), dp(14));
            awake.setTrackDrawable(track);
        }
        int[] trackColors = dark ? new int[]{0xff527ac1, 0xff626773}
                : new int[]{line, tint};
        awake.setTrackTintList(new ColorStateList(switchStates, trackColors));
        awake.setOnCheckedChangeListener((view, enabled) -> {
            preferences.edit().putBoolean("keepScreenOn", enabled).apply();
            setKeepScreenOn(enabled);
        });
        root.addView(awake);
    }

    private void connection() {
        if (busy) return;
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
                    connect(server.getText().toString().trim(), username, secret);
                    password.getText().clear();
                    dialog.dismiss();
                }));
        showForm(dialog);
    }

    private void showPrivacy() {
        AlertDialog.Builder privacy = dialog().setTitle("Mealie Shop privacy policy")
                .setMessage(android.text.Html.fromHtml(readPrivacyPolicy(),
                        android.text.Html.FROM_HTML_MODE_COMPACT))
                .setPositiveButton("Close", null);
        if (preferences.contains("token")) {
            privacy.setNeutralButton("Clear saved connection", (dialog, which) -> {
                preferences.edit().remove("server").remove("token").remove("list").apply();
                mealie = null;
                purchasedExpanded = false;
                entry.setText("");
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

    private void connect(String server, String tokenOrEmail, String password) {
        run(() -> {
            Mealie candidate = password == null ? new Mealie(server, tokenOrEmail)
                    : Mealie.signIn(server, tokenOrEmail, password);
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
                preferences.edit().putString("server", server).putString("token", candidate.sessionToken()).apply();
                mealie = candidate;
                setConnectionError(null);
                show(loaded);
            };
        }, true);
    }

    private void chooseList() {
        if (mealie == null) {
            connection();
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
        if (list == null || busy || polling || !screenIsOn()) return;

        polling = true;
        int generation = pollGeneration;
        Mealie client = mealie;
        String listId = list.optString("id");
        pollWorker.execute(() -> {
            JSONObject loaded = null;
            String failure = null;
            try {
                loaded = client.list(listId);
            } catch (Exception error) {
                failure = syncErrorMessage(error);
            }
            JSONObject result = loaded;
            String detail = failure;
            runOnUiThread(() -> {
                polling = false;
                if (generation != pollGeneration || !screenIsOn()) return;
                if (!Objects.equals(connectionError, detail)) setConnectionError(detail);
                if (result != null && !result.toString().equals(list.toString())) show(result);
            });
        });
    }

    private void setConnectionError(String detail) {
        connectionError = detail;
        boolean failed = detail != null;
        connectionButton.setText(failed ? "Connection !" : "Connection");
        connectionButton.setContentDescription(failed ? "Connection error" : null);
        connectionButton.setTextColor(failed ? (dark ? 0xffffb4a9 : 0xff9b2720) : accent);
        connectionButton.setBackground(selectable(
                failed ? (dark ? 0xff38211e : 0xfffbe5e1) : tint, 4));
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
        name.setText(entry.getText().toString());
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
                            () -> {
                                dialog.dismiss();
                                entry.setText("");
                            });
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
            runOnUiThread(() -> {
                if (!isDestroyed()) saved.run();
            });
            JSONObject loaded = mealie.list(id);
            return () -> show(loaded);
        });
    }

    private void show(JSONObject loaded) {
        if (list != loaded) setConnectionError(null);
        if (list != null && loaded != null && !list.optString("id").equals(loaded.optString("id"))) {
            purchasedExpanded = false;
        }
        list = loaded;
        rows.removeAllViews();
        entry.setEnabled(list != null);
        if (list == null) {
            currentList.setText("Shopping lists  ▾");
            status.setText("Choose a list or create one to start shopping.");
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
        ArrayList<JSONObject> purchased = new ArrayList<>();
        for (JSONObject item : sorted) {
            (item.optBoolean("checked") ? purchased : active).add(item);
        }
        renderCategories(active);
        if (!purchased.isEmpty()) {
            Button section = button("Purchased (" + purchased.size() + ")  "
                    + (purchasedExpanded ? "▴" : "▾"), false, () -> {
                purchasedExpanded = !purchasedExpanded;
                show(list);
            });
            section.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams sectionSize = new LinearLayout.LayoutParams(-1, dp(48));
            sectionSize.topMargin = dp(12);
            rows.addView(section, sectionSize);
            if (purchasedExpanded) renderCategories(purchased);
        }
        int remaining = active.size();
        status.setText(sorted.isEmpty() ? "This list is empty."
                : remaining + (remaining == 1 ? " item to get" : " items to get"));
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
            if (!busy) change(() -> mealie.check(id, !checked), () -> {});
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
        CharSequence previousStatus = status.getText();
        status.setText("Syncing with Mealie…");
        showFormStatus("Syncing with Mealie…");
        worker.execute(() -> {
            try {
                Runnable finish = work.apply();
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    status.setText(previousStatus);
                    showFormStatus("");
                    finish.run();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    String message = syncErrorMessage(error);
                    if (connecting) setConnectionError(message);
                    status.setText(connecting ? previousStatus : message);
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
