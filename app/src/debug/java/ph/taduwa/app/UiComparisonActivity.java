package ph.taduwa.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Debug-only native Android A/B preview for comparing Duwa Deck and Fiesta Grid.
 * Uses local sample data only; never touches permissions, services, or diagnostics.
 */
public class UiComparisonActivity extends Activity {

    private static final String KEY_STYLE = "ui_comparison_style";
    private static final String KEY_STATE = "ui_comparison_state";
    private static final String KEY_SETUP_OPEN = "ui_comparison_setup_open";

    public static final String EXTRA_STYLE = "extra_style";
    public static final String EXTRA_STATE = "extra_state";
    public static final String EXTRA_SETUP_OPEN = "extra_setup_open";

    private enum Style {
        DUWA_DECK,
        FIESTA_GRID
    }

    private enum SampleState {
        IDLE,
        BATTERY_SAVER,
        RECORDING,
        GAME_MISSING
    }

    private Style currentStyle = Style.DUWA_DECK;
    private SampleState currentState = SampleState.IDLE;
    private boolean recordingSetupOpen = false;
    private String currentAction = "record-and-play";

    private TextView tvPreviewPill;
    private Button btnStyleDeck;
    private Button btnStyleFiesta;
    private Button btnStateIdle;
    private Button btnStateWarning;
    private Button btnStateRecording;
    private Button btnStateMissing;
    private TextView tvEdition;
    private TextView tvVariantTitle;

    private LinearLayout layoutDevice;
    private View viewLogoMark;
    private TextView tvLogoText;
    private TextView tvSerial;
    private View layoutLaunch;
    private ImageView ivHeroArt;
    private TextView tvPanelLabel;
    private TextView tvDuwaNa;
    private TextView tvGame;
    private LinearLayout btnPrimary;
    private TextView tvPrimaryText;
    private TextView tvPrimarySymbol;
    private LinearLayout btnSecondary;
    private TextView tvSecondaryText;
    private TextView tvSecondarySymbol;
    private TextView tvBadge;
    private TextView tvMessage;
    private TextView tvSectionTitle;
    private TextView tvSectionTag;
    private LinearLayout layoutMetrics;
    private View divH;
    private View divV1;
    private View divV2;
    private TextView tvRamLabel;
    private TextView tvRamValue;
    private TextView tvHeatLabel;
    private TextView tvHeatValue;
    private TextView tvDisplayLabel;
    private TextView tvDisplayValue;
    private TextView tvNetLabel;
    private TextView tvNetValue;
    private LinearLayout layoutDetails;
    private TextView btnSummary;
    private LinearLayout layoutDetailsBody;
    private TextView tvSetup;
    private TextView btnSolo;
    private TextView tvCaption;
    private TextView tvFeedback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().getDecorView().setBackgroundColor(getColor(R.color.ui_comparison_sheet_bg));
        getWindow().setStatusBarColor(getColor(R.color.ui_comparison_sheet_ink));
        setContentView(R.layout.activity_ui_comparison);

        bindViews();
        if (savedInstanceState != null) {
            currentStyle = parseStyle(savedInstanceState.getString(KEY_STYLE), Style.DUWA_DECK);
            currentState = parseState(savedInstanceState.getString(KEY_STATE), SampleState.IDLE);
            recordingSetupOpen = savedInstanceState.getBoolean(KEY_SETUP_OPEN, false);
        }
        applyIntentExtras(getIntent());
        wireListeners();
        render();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyIntentExtras(intent);
        render();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(KEY_STYLE, currentStyle.name());
        outState.putString(KEY_STATE, currentState.name());
        outState.putBoolean(KEY_SETUP_OPEN, recordingSetupOpen);
    }

    private void bindViews() {
        tvPreviewPill = findViewById(R.id.tv_ui_comparison_preview_pill);
        btnStyleDeck = findViewById(R.id.btn_ui_comparison_style_deck);
        btnStyleFiesta = findViewById(R.id.btn_ui_comparison_style_fiesta);
        btnStateIdle = findViewById(R.id.btn_ui_comparison_state_idle);
        btnStateWarning = findViewById(R.id.btn_ui_comparison_state_warning);
        btnStateRecording = findViewById(R.id.btn_ui_comparison_state_recording);
        btnStateMissing = findViewById(R.id.btn_ui_comparison_state_missing);
        tvEdition = findViewById(R.id.tv_ui_comparison_edition);
        tvVariantTitle = findViewById(R.id.tv_ui_comparison_variant_title);

        layoutDevice = findViewById(R.id.layout_ui_comparison_device);
        viewLogoMark = findViewById(R.id.view_ui_comparison_logo_mark);
        tvLogoText = findViewById(R.id.tv_ui_comparison_logo_text);
        tvSerial = findViewById(R.id.tv_ui_comparison_serial);
        layoutLaunch = findViewById(R.id.layout_ui_comparison_launch);
        ivHeroArt = findViewById(R.id.iv_ui_comparison_hero);
        tvPanelLabel = findViewById(R.id.tv_ui_comparison_panel_label);
        tvDuwaNa = findViewById(R.id.tv_ui_comparison_duwa_na);
        tvGame = findViewById(R.id.tv_ui_comparison_game);
        btnPrimary = findViewById(R.id.btn_ui_comparison_primary);
        tvPrimaryText = findViewById(R.id.tv_ui_comparison_primary_text);
        tvPrimarySymbol = findViewById(R.id.tv_ui_comparison_primary_symbol);
        btnSecondary = findViewById(R.id.btn_ui_comparison_secondary);
        tvSecondaryText = findViewById(R.id.tv_ui_comparison_secondary_text);
        tvSecondarySymbol = findViewById(R.id.tv_ui_comparison_secondary_symbol);
        tvBadge = findViewById(R.id.tv_ui_comparison_badge);
        tvMessage = findViewById(R.id.tv_ui_comparison_message);
        tvSectionTitle = findViewById(R.id.tv_ui_comparison_section_title);
        tvSectionTag = findViewById(R.id.tv_ui_comparison_section_tag);
        layoutMetrics = findViewById(R.id.layout_ui_comparison_metrics);
        divH = findViewById(R.id.view_ui_comparison_div_h);
        divV1 = findViewById(R.id.view_ui_comparison_div_v1);
        divV2 = findViewById(R.id.view_ui_comparison_div_v2);
        tvRamLabel = findViewById(R.id.tv_ui_comparison_ram_label);
        tvRamValue = findViewById(R.id.tv_ui_comparison_ram_value);
        tvHeatLabel = findViewById(R.id.tv_ui_comparison_heat_label);
        tvHeatValue = findViewById(R.id.tv_ui_comparison_heat_value);
        tvDisplayLabel = findViewById(R.id.tv_ui_comparison_display_label);
        tvDisplayValue = findViewById(R.id.tv_ui_comparison_display_value);
        tvNetLabel = findViewById(R.id.tv_ui_comparison_net_label);
        tvNetValue = findViewById(R.id.tv_ui_comparison_net_value);
        layoutDetails = findViewById(R.id.layout_ui_comparison_details);
        btnSummary = findViewById(R.id.btn_ui_comparison_summary);
        layoutDetailsBody = findViewById(R.id.layout_ui_comparison_details_body);
        tvSetup = findViewById(R.id.tv_ui_comparison_setup);
        btnSolo = findViewById(R.id.btn_ui_comparison_solo);
        tvCaption = findViewById(R.id.tv_ui_comparison_caption);
        tvFeedback = findViewById(R.id.tv_ui_comparison_feedback);
    }

    private void wireListeners() {
        btnStyleDeck.setOnClickListener(v -> {
            currentStyle = Style.DUWA_DECK;
            render();
        });
        btnStyleFiesta.setOnClickListener(v -> {
            currentStyle = Style.FIESTA_GRID;
            render();
        });

        btnStateIdle.setOnClickListener(v -> selectState(SampleState.IDLE));
        btnStateWarning.setOnClickListener(v -> selectState(SampleState.BATTERY_SAVER));
        btnStateRecording.setOnClickListener(v -> selectState(SampleState.RECORDING));
        btnStateMissing.setOnClickListener(v -> selectState(SampleState.GAME_MISSING));

        btnSummary.setOnClickListener(v -> {
            recordingSetupOpen = !recordingSetupOpen;
            render();
        });

        btnPrimary.setOnClickListener(v -> showActionFeedback(currentAction));
        btnSecondary.setOnClickListener(v -> {
            if (currentState != SampleState.GAME_MISSING) {
                showActionFeedback("play");
            }
        });
        btnSolo.setOnClickListener(v -> showActionFeedback("record-only"));
    }

    private void selectState(SampleState state) {
        currentState = state;
        tvFeedback.setText(R.string.ui_comparison_feedback_default);
        render();
    }

    private void showActionFeedback(String action) {
        switch (action) {
            case "stop":
                tvFeedback.setText(R.string.ui_comparison_feedback_stop);
                break;
            case "record-only":
                tvFeedback.setText(R.string.ui_comparison_feedback_record_only);
                break;
            case "play":
                tvFeedback.setText(R.string.ui_comparison_feedback_play);
                break;
            case "record-and-play":
            default:
                tvFeedback.setText(R.string.ui_comparison_feedback_record_and_play);
                break;
        }
    }

    private void render() {
        renderChromePickers();
        Palette p = buildPalette(currentStyle);
        applyVariantChrome(p);
        applyStateContent(p);
    }

    private void renderChromePickers() {
        styleChipButton(btnStyleDeck, currentStyle == Style.DUWA_DECK);
        styleChipButton(btnStyleFiesta, currentStyle == Style.FIESTA_GRID);
        styleChipButton(btnStateIdle, currentState == SampleState.IDLE);
        styleChipButton(btnStateWarning, currentState == SampleState.BATTERY_SAVER);
        styleChipButton(btnStateRecording, currentState == SampleState.RECORDING);
        styleChipButton(btnStateMissing, currentState == SampleState.GAME_MISSING);

        GradientDrawable pill = new GradientDrawable();
        pill.setColor(getColor(R.color.ui_comparison_chip_bg));
        pill.setStroke(dp(1), getColor(R.color.ui_comparison_chip_border));
        pill.setCornerRadius(dp(6));
        tvPreviewPill.setBackground(pill);

        GradientDrawable feedbackBg = new GradientDrawable();
        feedbackBg.setColor(getColor(R.color.ui_comparison_chip_bg));
        feedbackBg.setStroke(dp(1), getColor(R.color.ui_comparison_sheet_rule));
        feedbackBg.setCornerRadius(dp(8));
        tvFeedback.setBackground(feedbackBg);
    }

    private void styleChipButton(Button button, boolean selected) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(8));
        bg.setColor(getColor(selected ? R.color.ui_comparison_sheet_ink : R.color.ui_comparison_chip_bg));
        bg.setStroke(dp(1), getColor(selected ? R.color.ui_comparison_sheet_ink : R.color.ui_comparison_chip_border));
        button.setBackground(bg);
        button.setTextColor(getColor(selected
                ? R.color.ui_comparison_chip_active_text
                : R.color.ui_comparison_sheet_ink));
    }

    private void applyVariantChrome(Palette p) {
        tvEdition.setText(p.isFiesta ? R.string.ui_comparison_edition_fiesta : R.string.ui_comparison_edition_deck);
        tvVariantTitle.setText(p.isFiesta ? R.string.ui_comparison_title_fiesta : R.string.ui_comparison_title_deck);
        tvCaption.setText(p.isFiesta ? R.string.ui_comparison_caption_fiesta : R.string.ui_comparison_caption_deck);

        // Mock device outer frame with Neo-Brutalist hard shadow
        layoutDevice.setBackground(createHardShadowBox(
                p.bg, p.shadow, p.deviceBorderPx, p.deviceRadiusPx, p.deviceShadowX, p.deviceShadowY));
        int basePad = dp(14);
        layoutDevice.setPadding(basePad, basePad, basePad + p.deviceShadowX, basePad + p.deviceShadowY);

        // Header mark + wordmark
        GradientDrawable markBg = new GradientDrawable();
        markBg.setColor(p.accent);
        markBg.setCornerRadius(dp(p.isFiesta ? 5 : 9));
        if (p.isFiesta) {
            markBg.setStroke(p.strokePx, p.ink);
        }
        LayerDrawable markLayers = new LayerDrawable(new Drawable[] {
                markBg,
                new GamepadMarkDrawable(p.onAccent, dp(2))
        });
        markLayers.setLayerInset(1, dp(5), dp(7), dp(5), dp(7));
        viewLogoMark.setBackground(markLayers);
        tvLogoText.setTextColor(p.ink);
        tvSerial.setTextColor(p.muted);

        // Launch deck card + hero artwork (Fiesta uses tilted Play Tile; Duwa Deck keeps original art)
        layoutLaunch.setBackground(createBorderedBox(p.panel, p.line, p.strokePx, p.radiusPx));
        ViewGroup.LayoutParams heroLp = ivHeroArt.getLayoutParams();
        if (p.isFiesta) {
            ivHeroArt.setImageResource(R.drawable.ui_comparison_hero_fiesta);
            ivHeroArt.clearColorFilter();
            ivHeroArt.setAlpha(1.0f);
            ivHeroArt.setScaleType(ImageView.ScaleType.FIT_CENTER);
            heroLp.width = dp(72);
            heroLp.height = dp(72);
            setMarginEnd(tvPanelLabel, dp(80));
            setMarginEnd(tvDuwaNa, dp(80));
            tvDuwaNa.setMinHeight(dp(48));
        } else {
            ivHeroArt.setImageResource(R.drawable.ui_comparison_hero);
            ivHeroArt.setColorFilter(p.art, PorterDuff.Mode.SRC_IN);
            ivHeroArt.setAlpha(0.49f);
            ivHeroArt.setScaleType(ImageView.ScaleType.FIT_END);
            heroLp.width = dp(156);
            heroLp.height = dp(122);
            setMarginEnd(tvPanelLabel, 0);
            setMarginEnd(tvDuwaNa, 0);
            tvDuwaNa.setMinHeight(0);
        }
        ivHeroArt.setLayoutParams(heroLp);

        tvPanelLabel.setBackgroundColor(p.panel);
        tvPanelLabel.setTextColor(p.muted);
        tvDuwaNa.setBackgroundColor(p.panel);
        tvDuwaNa.setTextColor(p.ink);
        tvGame.setBackgroundColor(p.panel);
        tvGame.setTextColor(p.muted);
        tvMessage.setTextColor(p.muted);

        // Device check 2x2 grid
        tvSectionTitle.setTextColor(p.ink);
        tvSectionTag.setTextColor(p.muted);
        layoutMetrics.setBackground(createBorderedBox(p.panel, p.line, p.strokePx, p.radiusPx));
        setDividerThickness(divH, true, p.strokePx, p.line);
        setDividerThickness(divV1, false, p.strokePx, p.line);
        setDividerThickness(divV2, false, p.strokePx, p.line);

        tvRamLabel.setTextColor(p.muted);
        tvHeatLabel.setTextColor(p.muted);
        tvDisplayLabel.setTextColor(p.muted);
        tvNetLabel.setTextColor(p.muted);
        tvRamValue.setTextColor(p.ink);
        tvHeatValue.setTextColor(p.ink);
        tvDisplayValue.setTextColor(p.ink);
        tvNetValue.setTextColor(p.ink);

        // Recording setup drawer
        layoutDetails.setBackground(createBorderedBox(p.soft, p.line, p.strokePx, p.radiusPx));
        btnSummary.setTextColor(p.ink);
        tvSetup.setTextColor(p.muted);
        btnSolo.setBackground(createBorderedBox(p.panel, p.line, p.strokePx, p.radiusPx));
        btnSolo.setTextColor(p.ink);
    }

    private void applyStateContent(Palette p) {
        boolean isRecording = currentState == SampleState.RECORDING;
        boolean isMissing = currentState == SampleState.GAME_MISSING;
        currentAction = isRecording ? "stop" : (isMissing ? "record-only" : "record-and-play");

        int primaryFill = isRecording ? p.record : p.accent;
        btnPrimary.setBackground(createPressableHardShadowBox(
                primaryFill,
                p.onAccent,
                p.shadow,
                p.strokePx,
                p.radiusPx,
                p.primaryShadowX,
                p.primaryShadowY));
        btnPrimary.setPadding(dp(12), dp(8), dp(12) + p.primaryShadowX, dp(8) + p.primaryShadowY);
        tvPrimaryText.setTextColor(p.onAccent);
        tvPrimarySymbol.setTextColor(p.onAccent);
        tvPrimaryText.setText(isRecording
                ? R.string.ui_comparison_action_stop
                : (isMissing
                        ? R.string.ui_comparison_action_start_recording
                        : R.string.ui_comparison_action_record_and_play));
        tvPrimarySymbol.setText(isRecording
                ? R.string.ui_comparison_symbol_stop
                : R.string.ui_comparison_symbol_play);

        btnSecondary.setEnabled(!isMissing);
        btnSecondary.setClickable(!isMissing);
        if (isMissing) {
            GradientDrawable disabledBg = new GradientDrawable();
            disabledBg.setColor(p.panel);
            disabledBg.setCornerRadius(p.radiusPx);
            disabledBg.setStroke(p.strokePx, p.line, dp(5), dp(4));
            btnSecondary.setBackground(disabledBg);
            tvSecondaryText.setTextColor(p.muted);
            tvSecondarySymbol.setTextColor(p.muted);
        } else {
            btnSecondary.setBackground(createBorderedBox(p.soft, p.line, p.strokePx, p.radiusPx));
            tvSecondaryText.setTextColor(p.ink);
            tvSecondarySymbol.setTextColor(p.ink);
        }
        tvSecondaryText.setText(isRecording
                ? R.string.ui_comparison_action_return_mlbb
                : R.string.ui_comparison_action_play_only);

        int badgeFill;
        int badgeText = p.onAccent;
        int badgeBorder = 0;
        switch (currentState) {
            case BATTERY_SAVER:
                badgeFill = p.warning;
                tvBadge.setText(R.string.ui_comparison_badge_warning);
                tvMessage.setText(R.string.ui_comparison_msg_warning);
                break;
            case RECORDING:
                badgeFill = p.record;
                tvBadge.setText(R.string.ui_comparison_badge_recording);
                tvMessage.setText(R.string.ui_comparison_msg_recording);
                break;
            case GAME_MISSING:
                badgeFill = p.soft;
                badgeText = p.ink;
                badgeBorder = p.line;
                tvBadge.setText(R.string.ui_comparison_badge_missing);
                tvMessage.setText(R.string.ui_comparison_msg_missing);
                break;
            case IDLE:
            default:
                badgeFill = p.accent;
                tvBadge.setText(R.string.ui_comparison_badge_idle);
                tvMessage.setText(R.string.ui_comparison_msg_idle);
                break;
        }
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(badgeFill);
        badgeBg.setCornerRadius(dp(4));
        if (badgeBorder != 0) {
            badgeBg.setStroke(dp(1), badgeBorder);
        }
        tvBadge.setBackground(badgeBg);
        tvBadge.setTextColor(badgeText);

        String profileName = getString(currentState == SampleState.BATTERY_SAVER
                ? R.string.ui_comparison_profile_lightweight
                : R.string.ui_comparison_profile_auto);
        btnSummary.setText(getString(
                recordingSetupOpen ? R.string.ui_comparison_summary_open : R.string.ui_comparison_summary_closed,
                profileName));
        layoutDetailsBody.setVisibility(recordingSetupOpen ? View.VISIBLE : View.GONE);
        tvSetup.setText(isRecording ? R.string.ui_comparison_setup_recording : R.string.ui_comparison_setup_idle);
        btnSolo.setVisibility((isRecording || isMissing) ? View.GONE : View.VISIBLE);
    }

    private void applyIntentExtras(Intent intent) {
        if (intent == null) {
            return;
        }
        if (intent.hasExtra(EXTRA_STYLE)) {
            String rawStyle = intent.getStringExtra(EXTRA_STYLE);
            if ("fiesta".equalsIgnoreCase(rawStyle)) {
                currentStyle = Style.FIESTA_GRID;
            } else if ("deck".equalsIgnoreCase(rawStyle)) {
                currentStyle = Style.DUWA_DECK;
            }
        }
        if (intent.hasExtra(EXTRA_STATE)) {
            String rawState = intent.getStringExtra(EXTRA_STATE);
            if ("warning".equalsIgnoreCase(rawState) || "battery".equalsIgnoreCase(rawState)) {
                currentState = SampleState.BATTERY_SAVER;
            } else if ("recording".equalsIgnoreCase(rawState)) {
                currentState = SampleState.RECORDING;
            } else if ("missing".equalsIgnoreCase(rawState)) {
                currentState = SampleState.GAME_MISSING;
            } else if ("idle".equalsIgnoreCase(rawState)) {
                currentState = SampleState.IDLE;
            }
        }
        if (intent.hasExtra(EXTRA_SETUP_OPEN)) {
            recordingSetupOpen = intent.getBooleanExtra(EXTRA_SETUP_OPEN, false);
        }
    }

    private static Style parseStyle(String raw, Style fallback) {
        try {
            return raw != null ? Style.valueOf(raw) : fallback;
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private static SampleState parseState(String raw, SampleState fallback) {
        try {
            return raw != null ? SampleState.valueOf(raw) : fallback;
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private static GradientDrawable createBorderedBox(int fill, int strokeColor, int strokePx, int radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setStroke(strokePx, strokeColor);
        gd.setCornerRadius(radiusPx);
        return gd;
    }

    private static LayerDrawable createHardShadowBox(
            int fill, int border, int strokePx, int radiusPx, int shadowX, int shadowY) {
        GradientDrawable shadow = new GradientDrawable();
        shadow.setColor(border);
        shadow.setCornerRadius(radiusPx);

        GradientDrawable face = new GradientDrawable();
        face.setColor(fill);
        face.setStroke(strokePx, border);
        face.setCornerRadius(radiusPx);

        LayerDrawable layers = new LayerDrawable(new Drawable[] { shadow, face });
        layers.setLayerInset(0, shadowX, shadowY, 0, 0);
        layers.setLayerInset(1, 0, 0, shadowX, shadowY);
        return layers;
    }

    private static StateListDrawable createPressableHardShadowBox(
            int fill, int border, int shadowColor, int strokePx, int radiusPx, int shadowX, int shadowY) {
        GradientDrawable shadow = new GradientDrawable();
        shadow.setColor(shadowColor);
        shadow.setCornerRadius(radiusPx);

        GradientDrawable normalFace = new GradientDrawable();
        normalFace.setColor(fill);
        normalFace.setStroke(strokePx, border);
        normalFace.setCornerRadius(radiusPx);

        LayerDrawable normal = new LayerDrawable(new Drawable[] { shadow, normalFace });
        normal.setLayerInset(0, shadowX, shadowY, 0, 0);
        normal.setLayerInset(1, 0, 0, shadowX, shadowY);

        GradientDrawable pressedFace = new GradientDrawable();
        pressedFace.setColor(fill);
        pressedFace.setStroke(strokePx, border);
        pressedFace.setCornerRadius(radiusPx);
        LayerDrawable pressed = new LayerDrawable(new Drawable[] { pressedFace });
        pressed.setLayerInset(0, shadowX, shadowY, 0, 0);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_pressed }, pressed);
        states.addState(new int[0], normal);
        return states;
    }

    private static void setDividerThickness(View view, boolean horizontal, int thicknessPx, int color) {
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        if (horizontal) {
            lp.height = thicknessPx;
        } else {
            lp.width = thicknessPx;
        }
        view.setLayoutParams(lp);
        view.setBackgroundColor(color);
    }

    private static void setMarginEnd(View view, int marginEndPx) {
        ViewGroup.LayoutParams rawLp = view.getLayoutParams();
        if (rawLp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) rawLp;
            mlp.setMarginEnd(marginEndPx);
            view.setLayoutParams(mlp);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private Palette buildPalette(Style style) {
        boolean fiesta = style == Style.FIESTA_GRID;
        if (fiesta) {
            return new Palette(
                    true,
                    getColor(R.color.ui_comparison_fiesta_bg),
                    getColor(R.color.ui_comparison_fiesta_panel),
                    getColor(R.color.ui_comparison_fiesta_ink),
                    getColor(R.color.ui_comparison_fiesta_muted),
                    getColor(R.color.ui_comparison_fiesta_line),
                    getColor(R.color.ui_comparison_fiesta_accent),
                    getColor(R.color.ui_comparison_fiesta_on),
                    getColor(R.color.ui_comparison_fiesta_soft),
                    getColor(R.color.ui_comparison_fiesta_shadow),
                    getColor(R.color.ui_comparison_fiesta_art),
                    getColor(R.color.ui_comparison_fiesta_warning),
                    getColor(R.color.ui_comparison_fiesta_record),
                    dp(5),
                    dp(8),
                    dp(2),
                    dp(2),
                    dp(6),
                    dp(7),
                    dp(3),
                    dp(3));
        }
        return new Palette(
                false,
                getColor(R.color.ui_comparison_deck_bg),
                getColor(R.color.ui_comparison_deck_panel),
                getColor(R.color.ui_comparison_deck_ink),
                getColor(R.color.ui_comparison_deck_muted),
                getColor(R.color.ui_comparison_deck_line),
                getColor(R.color.ui_comparison_deck_accent),
                getColor(R.color.ui_comparison_deck_on),
                getColor(R.color.ui_comparison_deck_soft),
                getColor(R.color.ui_comparison_deck_shadow),
                getColor(R.color.ui_comparison_deck_accent),
                getColor(R.color.ui_comparison_deck_warning),
                getColor(R.color.ui_comparison_deck_record),
                dp(12),
                dp(22),
                dp(1),
                dp(2),
                0,
                dp(7),
                0,
                dp(3));
    }

    private static final class Palette {
        final boolean isFiesta;
        final int bg;
        final int panel;
        final int ink;
        final int muted;
        final int line;
        final int accent;
        final int onAccent;
        final int soft;
        final int shadow;
        final int art;
        final int warning;
        final int record;
        final int radiusPx;
        final int deviceRadiusPx;
        final int strokePx;
        final int deviceBorderPx;
        final int deviceShadowX;
        final int deviceShadowY;
        final int primaryShadowX;
        final int primaryShadowY;

        Palette(
                boolean isFiesta,
                int bg,
                int panel,
                int ink,
                int muted,
                int line,
                int accent,
                int onAccent,
                int soft,
                int shadow,
                int art,
                int warning,
                int record,
                int radiusPx,
                int deviceRadiusPx,
                int strokePx,
                int deviceBorderPx,
                int deviceShadowX,
                int deviceShadowY,
                int primaryShadowX,
                int primaryShadowY) {
            this.isFiesta = isFiesta;
            this.bg = bg;
            this.panel = panel;
            this.ink = ink;
            this.muted = muted;
            this.line = line;
            this.accent = accent;
            this.onAccent = onAccent;
            this.soft = soft;
            this.shadow = shadow;
            this.art = art;
            this.warning = warning;
            this.record = record;
            this.radiusPx = radiusPx;
            this.deviceRadiusPx = deviceRadiusPx;
            this.strokePx = strokePx;
            this.deviceBorderPx = deviceBorderPx;
            this.deviceShadowX = deviceShadowX;
            this.deviceShadowY = deviceShadowY;
            this.primaryShadowX = primaryShadowX;
            this.primaryShadowY = primaryShadowY;
        }
    }

    /**
     * Draws the #gamepad header mark (viewBox 0 0 32 24) from the HTML study.
     */
    private static final class GamepadMarkDrawable extends Drawable {
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        GamepadMarkDrawable(int color, float strokeWidth) {
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            strokePaint.setColor(color);
            strokePaint.setStrokeWidth(strokeWidth);

            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(color);
        }

        @Override
        public void draw(Canvas canvas) {
            android.graphics.Rect b = getBounds();
            float sx = b.width() / 32f;
            float sy = b.height() / 24f;
            canvas.save();
            canvas.translate(b.left, b.top);
            canvas.scale(sx, sy);

            Path body = new Path();
            body.moveTo(9f, 5f);
            body.lineTo(23f, 5f);
            body.cubicTo(28f, 5f, 30f, 9f, 31f, 15f);
            body.cubicTo(31.9f, 19f, 28.9f, 21f, 26.4f, 18.7f);
            body.lineTo(22f, 15f);
            body.lineTo(10f, 15f);
            body.lineTo(5.6f, 18.7f);
            body.cubicTo(3.1f, 21f, 0f, 19f, 0.9f, 15f);
            body.cubicTo(2f, 9f, 4f, 5f, 9f, 5f);
            body.close();
            canvas.drawPath(body, strokePaint);

            canvas.drawLine(6f, 10f, 13f, 10f, strokePaint);
            canvas.drawLine(9.5f, 6.5f, 9.5f, 13.5f, strokePaint);
            canvas.drawCircle(22f, 10f, 1.5f, fillPaint);
            canvas.drawCircle(26f, 12.5f, 1.5f, fillPaint);
            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) {
            strokePaint.setAlpha(alpha);
            fillPaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            strokePaint.setColorFilter(colorFilter);
            fillPaint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
