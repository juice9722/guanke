package edu.ustc.classroom.android;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

final class UiKit {
    static final int INK = 0xff213c2e;
    static final int MUTED = 0xff58685d;
    static final int BLUE = 0xff385e48;
    static final int PALE = 0xffe2ecdf;
    static final int CANVAS = 0xfff0f3ed;
    static final int WHITE = 0xffffffff;
    static final int LINE = 0xffdbe4d8;
    static final int SOFT = 0xfff8faf6;
    static final int MINT = 0xffd8e8dc;
    static final int AMBER = 0xffb9782d;
    private final Context context;

    UiKit(Context context) { this.context = context; }
    int dp(int value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }

    GradientDrawable shape(int color, int radius) {
        var shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    GradientDrawable navigationSurface() {
        var surface = shape(WHITE, 26);
        surface.setStroke(dp(1), LINE);
        return surface;
    }

    LinearLayout column() {
        var column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    LinearLayout card(LinearLayout parent) {
        var card = column();
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        var surface = shape(WHITE, 18);
        surface.setStroke(dp(1), LINE);
        card.setBackground(surface);
        card.setElevation(dp(1));
        var layout = new LinearLayout.LayoutParams(-1, -2);
        layout.setMargins(0, dp(10), 0, dp(10));
        parent.addView(card, layout);
        return card;
    }

    LinearLayout surface(LinearLayout parent) {
        var surface = column();
        surface.setPadding(dp(16), dp(8), dp(16), dp(8));
        var background = shape(0xfffbfdf9, 20);
        background.setStroke(dp(1), LINE);
        surface.setBackground(background);
        var layout = new LinearLayout.LayoutParams(-1, -2);
        layout.setMargins(0, dp(8), 0, dp(8));
        parent.addView(surface, layout);
        return surface;
    }

    LinearLayout sectionHeader(LinearLayout parent, String title, String action, Runnable callback) {
        var row = row(parent);
        var heading = text(row, title, 18, INK, true);
        heading.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (!action.isBlank() && callback != null) {
            var button = textAction(row, action, callback);
            button.setTextSize(13);
        }
        return row;
    }

    LinearLayout section(LinearLayout parent, String title) {
        var section = column();
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(16);
        parent.addView(section, params);
        if (!title.isBlank()) { text(section, title, 18, INK, true); }
        return section;
    }

    LinearLayout row(LinearLayout parent) {
        var row = new LinearLayout(context);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    void equal(View view) {
        var params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(dp(3), dp(2), dp(3), dp(2));
        view.setLayoutParams(params);
    }

    Button textAction(LinearLayout parent, String title, Runnable action) {
        var button = (com.google.android.material.button.MaterialButton) button(parent, title, false, action);
        button.setBackgroundTintList(ColorStateList.valueOf(android.graphics.Color.TRANSPARENT));
        button.setStrokeWidth(0);
        button.setMinHeight(dp(48));
        button.setMinWidth(dp(48));
        button.setTextSize(14);
        button.setPadding(dp(4), dp(4), dp(4), dp(4));
        var params = new LinearLayout.LayoutParams(-2, -2);
        button.setLayoutParams(params);
        return button;
    }

    Button menuRow(LinearLayout parent, String title, String kind, Runnable action) {
        var button = (com.google.android.material.button.MaterialButton) textAction(parent, title, action);
        button.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        button.setMinHeight(dp(54));
        button.setTextSize(15);
        button.setTextColor(INK);
        button.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        var icon = new NavigationIcon(kind, BLUE);
        icon.setBounds(0, 0, dp(21), dp(21));
        var arrow = new NavigationIcon("箭头", MUTED);
        arrow.setBounds(0, 0, dp(16), dp(16));
        button.setCompoundDrawables(icon, null, arrow, null);
        button.setCompoundDrawablePadding(dp(12));
        return button;
    }

    void copyRow(LinearLayout parent, String label, String value, String tag, Runnable copy) {
        text(parent, label, 13, MUTED, false);
        var row = row(parent);
        var display = text(row, value, 15, INK, false);
        display.setTextIsSelectable(true);
        display.setTag(tag);
        display.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        var button = (com.google.android.material.button.MaterialButton) button(row, "复制", false, copy);
        button.setStrokeColor(ColorStateList.valueOf(BLUE));
        button.setStrokeWidth(dp(1));
        button.setTextSize(14);
        button.setMinHeight(dp(44));
        button.setMinWidth(dp(60));
        button.setContentDescription("复制" + label);
        button.setTag("copy-" + tag);
        var layout = new LinearLayout.LayoutParams(-2, -2);
        layout.leftMargin = dp(12);
        button.setLayoutParams(layout);
    }

    Button actionTile(LinearLayout parent, String title, String kind, Runnable action) {
        var button = (com.google.android.material.button.MaterialButton) button(parent, title, false, action);
        button.setTextSize(13);
        button.setTextColor(INK);
        button.setMinHeight(dp(82));
        button.setGravity(android.view.Gravity.CENTER);
        button.setBackgroundTintList(ColorStateList.valueOf(0xfff8fbf6));
        button.setStrokeColor(ColorStateList.valueOf(LINE));
        var icon = new NavigationIcon(kind, BLUE);
        icon.setBounds(0, 0, dp(24), dp(24));
        button.setCompoundDrawables(null, icon, null, null);
        button.setCompoundDrawablePadding(dp(8));
        button.setContentDescription(title);
        return button;
    }

    Button listRow(LinearLayout parent, String title, String metadata, String kind, Runnable action) {
        String value = title + (metadata.isBlank() ? "" : "\n" + metadata);
        var styled = new android.text.SpannableString(value);
        styled.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, title.length(), 0);
        if (value.length() > title.length()) {
            styled.setSpan(new android.text.style.ForegroundColorSpan(MUTED), title.length(), value.length(), 0);
            styled.setSpan(new android.text.style.RelativeSizeSpan(.88f), title.length(), value.length(), 0);
        }
        var button = (com.google.android.material.button.MaterialButton) textAction(parent, value, action);
        button.setText(styled);
        button.setTextColor(INK);
        button.setTextSize(15);
        button.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        button.setMinHeight(dp(64));
        button.setPadding(dp(4), dp(8), dp(4), dp(8));
        button.setMaxLines(3);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        button.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        var icon = new NavigationIcon(kind, BLUE);
        icon.setBounds(0, 0, dp(21), dp(21));
        var arrow = new NavigationIcon("箭头", MUTED);
        arrow.setBounds(0, 0, dp(15), dp(15));
        button.setCompoundDrawables(icon, null, arrow, null);
        button.setCompoundDrawablePadding(dp(12));
        button.setContentDescription(title + (metadata.isBlank() ? "" : "，" + metadata));
        return button;
    }

    void profileIdentity(LinearLayout parent, String name, String role) {
        var panel = row(parent);
        panel.setPadding(dp(18), dp(22), dp(18), dp(22));
        panel.setBackground(new ObservatoryDrawable(dp(22)));
        var avatar = text(panel, "", 22, WHITE, true);
        avatar.setBackground(shape(0x28ffffff, 28));
        var icon = new NavigationIcon("我的", WHITE);
        icon.setBounds(0, 0, dp(30), dp(30));
        avatar.setCompoundDrawables(null, icon, null, null);
        avatar.setPadding(dp(13), dp(12), dp(13), 0);
        avatar.setLayoutParams(new LinearLayout.LayoutParams(dp(56), dp(56)));
        avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var identity = column();
        identity.setPadding(dp(14), 0, 0, 0);
        panel.addView(identity, new LinearLayout.LayoutParams(0, -2, 1));
        text(identity, name, 21, WHITE, true);
        text(identity, role, 13, 0xffdeecd9, false);
    }

    Button listButton(LinearLayout parent, String title, String metadata, String note, Runnable action) {
        String value = title + "\n" + metadata + (note.isBlank() ? "" : "\n" + note);
        var styled = new android.text.SpannableString(value);
        styled.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, title.length(), 0);
        styled.setSpan(new android.text.style.RelativeSizeSpan(16f / 14), 0, title.length(), 0);
        int symbolEnd = title.indexOf(' ');
        if (symbolEnd > 0 && symbolEnd <= 3) {
            styled.setSpan(new android.text.style.RelativeSizeSpan(24f / 16), 0, symbolEnd, 0);
        }
        styled.setSpan(new android.text.style.ForegroundColorSpan(MUTED), title.length(), value.length(), 0);
        var button = (com.google.android.material.button.MaterialButton) button(parent, value, false, action);
        button.setText(styled);
        button.setTextSize(14);
        button.setTextColor(INK);
        button.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        button.setBackgroundTintList(ColorStateList.valueOf(WHITE));
        button.setPadding(dp(14), dp(12), dp(14), dp(12));
        button.setMaxLines(3);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        button.setContentDescription(title + "，" + metadata + "，查看详情");
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(4), 0, dp(4));
        button.setLayoutParams(params);
        return button;
    }

    void divider(LinearLayout parent) {
        var line = new View(context);
        line.setBackgroundColor(LINE);
        parent.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    void metrics(LinearLayout parent, String[] values, String[] labels) {
        var row = row(parent);
        for (int i = 0; i < values.length; i++) {
            var cell = column();
            row.addView(cell);
            equal(cell);
            var value = text(cell, values[i], 26, INK, true);
            value.setGravity(android.view.Gravity.CENTER);
            var label = text(cell, labels[i], 12, MUTED, false);
            label.setGravity(android.view.Gravity.CENTER);
        }
    }

    LinearLayout metricBand(LinearLayout parent, String[] values, String[] labels) {
        var panel = column();
        panel.setPadding(dp(8), dp(14), dp(8), dp(14));
        panel.setBackground(shape(MINT, 20));
        var layout = new LinearLayout.LayoutParams(-1, -2);
        layout.setMargins(0, dp(10), 0, dp(8));
        parent.addView(panel, layout);
        metrics(panel, values, labels);
        return panel;
    }

    void insight(LinearLayout parent, String title, String detail, boolean needsAttention) {
        var panel = row(parent);
        panel.setPadding(dp(14), dp(10), dp(14), dp(10));
        var background = shape(needsAttention ? 0xfffff3df : 0xffedf5eb, 16);
        background.setStroke(dp(1), needsAttention ? 0xffe9c88e : 0xffcfe0cb);
        panel.setBackground(background);
        var layout = new LinearLayout.LayoutParams(-1, -2);
        layout.setMargins(0, dp(8), 0, dp(8));
        panel.setLayoutParams(layout);
        var marker = new View(context);
        marker.setBackground(shape(needsAttention ? AMBER : BLUE, 4));
        var markerLayout = new LinearLayout.LayoutParams(dp(4), dp(38));
        markerLayout.setMargins(0, 0, dp(12), 0);
        panel.addView(marker, markerLayout);
        var copy = column();
        panel.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        text(copy, title, 15, INK, true);
        if (!detail.isBlank()) { text(copy, detail, 13, MUTED, false); }
    }

    void hero(LinearLayout parent, String title, String description) {
        var panel = column();
        panel.setPadding(dp(20), dp(18), dp(20), dp(18));
        panel.setBackground(new ObservatoryDrawable(dp(24)));
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(12), 0, dp(8));
        parent.addView(panel, params);
        text(panel, title, 22, WHITE, true);
        if (!description.isBlank()) { text(panel, description, 14, 0xffdeecd9, false); }
    }

    void navIcon(Button button, String kind, boolean selected) {
        var icon = new NavigationIcon(kind, selected ? BLUE : MUTED);
        icon.setBounds(0, 0, dp(22), dp(22));
        button.setCompoundDrawables(null, icon, null, null);
        button.setCompoundDrawablePadding(dp(4));
        button.setPadding(dp(4), dp(8), dp(4), dp(8));
        button.setTextSize(12);
        button.setTextColor(selected ? BLUE : MUTED);
        button.setBackgroundTintList(null);
        android.graphics.drawable.Drawable content = selected
                ? shape(PALE, 24)
                : new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x1832666e),
                content, null));
        button.setSelected(selected);
    }

    TextView text(LinearLayout parent, String value, int size, int color, boolean bold) {
        var text = new TextView(context);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        text.setPadding(0, dp(6), 0, dp(6));
        text.setLineSpacing(dp(3), 1);
        parent.addView(text, new LinearLayout.LayoutParams(-1, -2));
        return text;
    }

    void requirement(LinearLayout parent, String value) {
        var row = row(parent);
        row.setPadding(dp(2), 0, dp(2), 0);
        var check = text(row, "✓", 13, BLUE, true);
        check.setGravity(android.view.Gravity.CENTER);
        check.setBackground(shape(PALE, 14));
        check.setPadding(0, 0, 0, 0);
        var checkLayout = new LinearLayout.LayoutParams(dp(24), dp(24));
        checkLayout.setMargins(0, 0, dp(8), 0);
        check.setLayoutParams(checkLayout);
        var copy = text(row, value, 13, MUTED, false);
        copy.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
    }

    EditText field(LinearLayout parent, String tag, String label, String hint, boolean secret) {
        var field = new com.google.android.material.textfield.TextInputEditText(context);
        field.setId(View.generateViewId());
        if (label != null && !label.isBlank()) {
            var title = text(parent, label, 14, INK, true);
            title.setLabelFor(field.getId());
        }
        field.setTag(tag);
        field.setHint(hint);
        field.setTextSize(16);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setSingleLine(true);
        field.setSaveEnabled(false);
        field.setInputType(InputType.TYPE_CLASS_TEXT | (secret
                ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_VARIATION_NORMAL));
        field.setPadding(dp(14), dp(12), dp(14), dp(12));
        field.setBackground(null);
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        field.setMinHeight(dp(52));
        var container = new com.google.android.material.textfield.TextInputLayout(context);
        container.setHintEnabled(false);
        container.setBoxBackgroundMode(com.google.android.material.textfield.TextInputLayout.BOX_BACKGROUND_OUTLINE);
        container.setBoxCornerRadii(dp(12), dp(12), dp(12), dp(12));
        container.setBoxBackgroundColor(SOFT);
        container.setBoxStrokeColorStateList(new ColorStateList(
                new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_focused}, {}},
                new int[]{LINE, BLUE, 0xff849789}));
        container.setBoxStrokeWidth(dp(1));
        container.setBoxStrokeWidthFocused(dp(2));
        if (secret) { container.setEndIconMode(com.google.android.material.textfield.TextInputLayout.END_ICON_PASSWORD_TOGGLE); }
        container.addView(field, new LinearLayout.LayoutParams(-1, -2));
        container.setErrorIconDrawable(null);
        container.setErrorTextColor(android.content.res.ColorStateList.valueOf(0xff9b453e));
        field.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) { container.setError(null); }
            public void afterTextChanged(android.text.Editable s) { }
        });
        parent.addView(container, params);
        return field;
    }

    void error(EditText field, String message) {
        var layout = inputLayout(field);
        if (layout != null) { layout.setError(message); }
    }

    void helper(EditText field, String message) {
        var layout = inputLayout(field);
        if (layout == null) { return; }
        layout.setHelperTextColor(ColorStateList.valueOf(MUTED));
        layout.setHelperText(message == null || message.isEmpty() ? null : message);
    }

    private com.google.android.material.textfield.TextInputLayout inputLayout(EditText field) {
        android.view.ViewParent parent = field.getParent();
        while (parent != null && !(parent instanceof com.google.android.material.textfield.TextInputLayout)) {
            parent = parent.getParent();
        }
        if (parent instanceof com.google.android.material.textfield.TextInputLayout layout) {
            return layout;
        }
        return null;
    }

    Button button(LinearLayout parent, String title, boolean primary, Runnable action) {
        var button = new com.google.android.material.button.MaterialButton(context);
        button.setText(title);
        button.setAllCaps(false);
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setTextSize(16);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{MUTED, primary ? WHITE : BLUE}));
        button.setMinHeight(dp(52));
        button.setPadding(dp(12), dp(10), dp(12), dp(10));
        button.setCornerRadius(dp(12));
        button.setStrokeWidth(primary ? 0 : dp(1));
        button.setStrokeColor(ColorStateList.valueOf(0xffcbdac6));
        button.setBackgroundTintList(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{LINE, primary ? BLUE : SOFT}));
        button.setRippleColor(ColorStateList.valueOf(primary ? 0x33ffffff : 0x18385e48));
        button.setOnClickListener(view -> {
            view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            action.run();
        });
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(6), 0, dp(6));
        parent.addView(button, params);
        return button;
    }
}
