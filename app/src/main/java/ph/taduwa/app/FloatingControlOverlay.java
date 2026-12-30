package ph.taduwa.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Persistent Option B "Pop Icon" overlay over MLBB supporting three states:
 * IDLE (lime bullseye -> tap for New Record), RECORDING (coral -> Pause/Shot/Stop),
 * and PAUSED (amber -> Resume/Shot/Stop), plus a lazy lower-center drag-to-dismiss target.
 */
public final class FloatingControlOverlay {

    public enum OverlayState {
        IDLE,
        RECORDING,
        PAUSED
    }

    public interface OnOverlayActionListener {
        void onStartNewRecordingRequested();

        void onTogglePauseRequested();

        void onScreenshotRequested();

        void onHideRequested();

        void onStopRequested();

        void onRestoreBoostRequested();

        void onDismissRequested();
    }

    private static final long DIM_DELAY_MS = 3000L;
    private static final long AUTO_COLLAPSE_MS = 4500L;
    private static final int DISMISS_TARGET_DP = 60;
    private static final int DISMISS_BOTTOM_MARGIN_DP = 44;
    private static final int DISMISS_HIT_RADIUS_DP = 84;

    private final Context context;
    private final WindowManager windowManager;
    private final OnOverlayActionListener actionListener;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private LinearLayout rootView;
    private LinearLayout collapsedBadge;
    private TextView audioWarning;
    private LinearLayout idleExpandedPanel;
    private LinearLayout activeExpandedPanel;
    private LinearLayout idleRestoreButton;
    private LinearLayout activeRestoreButton;
    private TextView timerText;
    private LinearLayout pauseButton;
    private BracketReticleDrawable collapsedReticleDrawable;
    private BracketReticleDrawable expandedReticleDrawable;
    private PauseResumeDrawable pauseResumeDrawable;
    private GradientDrawable pauseButtonBg;
    private WindowManager.LayoutParams layoutParams;

    private View dismissView;
    private DismissTargetDrawable dismissTargetDrawable;
    private boolean inDismissZone = false;

    private OverlayState overlayState = OverlayState.RECORDING;
    private float currentWindowAlpha = 1.0f;
    private boolean expanded = false;
    private boolean showing = false;
    private boolean boostActive = false;

    private int inkColor;
    private int creamColor;
    private int amberColor;
    private int limeColor;
    private int coralDotColor;
    private int coralStopColor;

    private final Runnable timerRunnable = new Runnable() {
        @Override
        public void run() {
            if (!showing || !expanded || overlayState == OverlayState.IDLE) {
                return;
            }
            updateTimerText();
            handler.postDelayed(this, 1000L);
        }
    };

    private final Runnable dimRunnable = () -> {
        if (showing && rootView != null && !expanded) {
            setWindowAlpha(0.65f);
        }
    };

    private final Runnable autoCollapseRunnable = () -> {
        if (showing && expanded) {
            setExpanded(false);
        }
    };

    public FloatingControlOverlay(Context context, OnOverlayActionListener actionListener) {
        this.context = context.getApplicationContext();
        this.windowManager = (WindowManager) this.context.getSystemService(Context.WINDOW_SERVICE);
        this.actionListener = actionListener;
    }

    public boolean isShowing() {
        return showing;
    }

    public void show(OverlayState initialState) {
        if (windowManager == null || !Settings.canDrawOverlays(context)) {
            return;
        }
        if (showing) {
            setOverlayState(initialState);
            return;
        }
        overlayState = initialState != null ? initialState : OverlayState.RECORDING;
        buildViewHierarchy();

        int[] screen = readScreenSize();
        layoutParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        layoutParams.gravity = Gravity.TOP | Gravity.START;
        layoutParams.x = Math.max(0, (screen[0] / 2) - dp(26));
        layoutParams.y = dp(28);
        layoutParams.alpha = 1.0f;
        currentWindowAlpha = 1.0f;

        windowManager.addView(rootView, layoutParams);
        showing = true;
        applyStateVisuals();
        setExpanded(false);
    }

    public void setOverlayState(OverlayState nextState) {
        if (!showing || nextState == null) {
            return;
        }
        OverlayState previous = overlayState;
        overlayState = nextState;
        applyStateVisuals();
        updateTimerText();

        if (previous == OverlayState.RECORDING && nextState == OverlayState.IDLE && expanded) {
            setExpanded(false);
        } else if (previous == OverlayState.IDLE && nextState == OverlayState.RECORDING && expanded) {
            setExpanded(false);
        } else if (expanded) {
            setExpanded(true);
        }
    }

    public void hide() {
        handler.removeCallbacksAndMessages(null);
        removeDismissTarget();
        if (showing && windowManager != null && rootView != null) {
            try {
                windowManager.removeViewImmediate(rootView);
            } catch (RuntimeException ignored) {
            }
        }
        rootView = null;
        collapsedBadge = null;
        audioWarning = null;
        idleExpandedPanel = null;
        activeExpandedPanel = null;
        idleRestoreButton = null;
        activeRestoreButton = null;
        timerText = null;
        pauseButton = null;
        collapsedReticleDrawable = null;
        expandedReticleDrawable = null;
        pauseResumeDrawable = null;
        pauseButtonBg = null;
        showing = false;
        expanded = false;
    }

    public void setBoostActive(boolean active) {
        this.boostActive = active;
        int vis = active ? View.VISIBLE : View.GONE;
        if (idleRestoreButton != null) {
            idleRestoreButton.setVisibility(vis);
        }
        if (activeRestoreButton != null) {
            activeRestoreButton.setVisibility(vis);
        }
        if (showing && expanded && rootView != null) {
            rootView.post(this::clampPositionToScreen);
        }
    }

    public void setTemporarilyHidden(boolean hidden) {
        if (rootView != null) {
            rootView.setVisibility(hidden ? View.INVISIBLE : View.VISIBLE);
        }
    }

    /**
     * Pure hit-test geometry for the lower-center dismiss zone (unit-tested in portrait and landscape).
     */
    static boolean isInsideDismissZone(
            int floaterCenterX,
            int floaterCenterY,
            int screenWidth,
            int screenHeight,
            int bottomMarginPx,
            int targetSizePx,
            int hitRadiusPx) {
        if (screenWidth <= 0 || screenHeight <= 0 || hitRadiusPx <= 0) {
            return false;
        }
        int targetCenterX = screenWidth / 2;
        int targetCenterY = screenHeight - bottomMarginPx - (targetSizePx / 2);
        return isWithinDistance(floaterCenterX, floaterCenterY, targetCenterX, targetCenterY, hitRadiusPx);
    }

    static boolean isWithinDistance(int x1, int y1, int x2, int y2, int radiusPx) {
        if (radiusPx <= 0) {
            return false;
        }
        long dx = (long) x1 - x2;
        long dy = (long) y1 - y2;
        return (dx * dx + dy * dy) <= ((long) radiusPx * radiusPx);
    }

    private void buildViewHierarchy() {
        creamColor = context.getColor(R.color.fiesta_icon_cream);
        int panelColor = context.getColor(R.color.fiesta_pop_panel);
        int lilacColor = context.getColor(R.color.fiesta_icon_lilac);
        inkColor = context.getColor(R.color.fiesta_icon_ink);
        amberColor = context.getColor(R.color.fiesta_pop_amber);
        limeColor = context.getColor(R.color.fiesta_icon_lime);
        coralDotColor = context.getColor(R.color.fiesta_pop_coral_dot);
        coralStopColor = context.getColor(R.color.fiesta_pop_coral_stop);
        int shadowOffsetPx = dp(2);

        rootView = new LinearLayout(context);
        rootView.setOrientation(LinearLayout.HORIZONTAL);
        rootView.setGravity(Gravity.CENTER_VERTICAL);
        rootView.setPadding(0, 0, shadowOffsetPx, shadowOffsetPx);

        GradientDrawable tileShadow = new GradientDrawable();
        tileShadow.setColor(inkColor);
        tileShadow.setCornerRadius(dp(8));

        GradientDrawable tileFace = new GradientDrawable();
        tileFace.setColor(creamColor);
        tileFace.setStroke(dp(2), inkColor);
        tileFace.setCornerRadius(dp(8));

        LayerDrawable tileLayers = new LayerDrawable(new Drawable[] { tileShadow, tileFace });
        tileLayers.setLayerInset(0, shadowOffsetPx, shadowOffsetPx, 0, 0);
        tileLayers.setLayerInset(1, 0, 0, shadowOffsetPx, shadowOffsetPx);
        rootView.setBackground(tileLayers);

        // 1. Collapsed Style 1B: compact 48x48 dp Option B corner-bracket square
        collapsedBadge = new LinearLayout(context);
        collapsedBadge.setOrientation(LinearLayout.HORIZONTAL);
        collapsedBadge.setGravity(Gravity.CENTER);
        collapsedBadge.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        collapsedBadge.setClickable(true);
        collapsedBadge.setFocusable(true);

        collapsedReticleDrawable = new BracketReticleDrawable(limeColor, inkColor);
        collapsedBadge.addView(createDrawableView(dp(32), collapsedReticleDrawable));
        audioWarning = new TextView(context);
        audioWarning.setGravity(Gravity.CENTER);
        audioWarning.setTextColor(inkColor);
        audioWarning.setTextSize(11f);
        audioWarning.setTypeface(Typeface.DEFAULT_BOLD);
        audioWarning.setVisibility(View.GONE);
        collapsedBadge.addView(audioWarning);
        rootView.addView(collapsedBadge);

        // 2. Idle expanded panel: [● Record] [—]
        idleExpandedPanel = new LinearLayout(context);
        idleExpandedPanel.setOrientation(LinearLayout.HORIZONTAL);
        idleExpandedPanel.setGravity(Gravity.CENTER_VERTICAL);
        idleExpandedPanel.setPadding(dp(5), dp(3), dp(5), dp(3));
        idleExpandedPanel.setVisibility(View.GONE);

        LinearLayout recordNewButton = new LinearLayout(context);
        recordNewButton.setOrientation(LinearLayout.HORIZONTAL);
        recordNewButton.setGravity(Gravity.CENTER);
        recordNewButton.setMinimumWidth(dp(96));
        recordNewButton.setPadding(dp(12), dp(6), dp(12), dp(6));
        recordNewButton.setClickable(true);
        recordNewButton.setFocusable(true);
        recordNewButton.setContentDescription(context.getString(R.string.fiesta_pop_cd_start_new));
        LinearLayout.LayoutParams recBtnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48));
        recBtnLp.setMarginEnd(dp(5));
        recordNewButton.setLayoutParams(recBtnLp);
        recordNewButton.setBackground(createActionTileBg(limeColor, inkColor));

        View recDot = new View(context);
        GradientDrawable recDotBg = new GradientDrawable();
        recDotBg.setShape(GradientDrawable.OVAL);
        recDotBg.setColor(coralDotColor);
        recDotBg.setStroke(dp(1), inkColor);
        recDot.setBackground(recDotBg);
        recDot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams recDotLp = new LinearLayout.LayoutParams(dp(10), dp(10));
        recDotLp.setMarginEnd(dp(6));
        recDot.setLayoutParams(recDotLp);
        recordNewButton.addView(recDot);

        TextView recLabel = new TextView(context);
        recLabel.setText(R.string.fiesta_pop_record_label);
        recLabel.setTextColor(inkColor);
        recLabel.setTextSize(12f);
        recLabel.setTypeface(Typeface.DEFAULT_BOLD);
        recLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        recordNewButton.addView(recLabel);

        recordNewButton.setOnClickListener(v -> {
            setExpanded(false);
            if (actionListener != null) {
                actionListener.onStartNewRecordingRequested();
            }
        });
        idleExpandedPanel.addView(recordNewButton);

        idleRestoreButton = new LinearLayout(context);
        idleRestoreButton.setOrientation(LinearLayout.HORIZONTAL);
        idleRestoreButton.setGravity(Gravity.CENTER);
        idleRestoreButton.setPadding(dp(10), dp(6), dp(10), dp(6));
        idleRestoreButton.setClickable(true);
        idleRestoreButton.setFocusable(true);
        idleRestoreButton.setContentDescription(context.getString(R.string.fiesta_pop_cd_restore));
        LinearLayout.LayoutParams idleRestoreLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48));
        idleRestoreLp.setMarginEnd(dp(5));
        idleRestoreButton.setLayoutParams(idleRestoreLp);
        idleRestoreButton.setBackground(createActionTileBg(amberColor, inkColor));
        View idleRestoreIcon = createDrawableView(dp(18), new RestoreArrowDrawable(inkColor));
        LinearLayout.LayoutParams idleRestoreIconLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        idleRestoreIconLp.setMarginEnd(dp(5));
        idleRestoreIcon.setLayoutParams(idleRestoreIconLp);
        idleRestoreButton.addView(idleRestoreIcon);
        TextView idleRestoreLabel = new TextView(context);
        idleRestoreLabel.setText(R.string.fiesta_pop_restore_label);
        idleRestoreLabel.setTextColor(inkColor);
        idleRestoreLabel.setTextSize(12f);
        idleRestoreLabel.setTypeface(Typeface.DEFAULT_BOLD);
        idleRestoreLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        idleRestoreButton.addView(idleRestoreLabel);
        idleRestoreButton.setVisibility(boostActive ? View.VISIBLE : View.GONE);
        idleRestoreButton.setOnClickListener(v -> {
            setExpanded(false);
            if (actionListener != null) {
                actionListener.onRestoreBoostRequested();
            }
        });
        idleExpandedPanel.addView(idleRestoreButton);

        idleExpandedPanel.addView(createCloseButton());
        idleExpandedPanel.addView(createCollapseButton(lilacColor));
        rootView.addView(idleExpandedPanel);

        // 3. Active expanded panel: [+] MM:SS | Pause/Resume | Screenshot | Stop | Collapse
        activeExpandedPanel = new LinearLayout(context);
        activeExpandedPanel.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout bottom = new LinearLayout(context);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(0, dp(4), 0, 0);
        activeExpandedPanel.setGravity(Gravity.CENTER_VERTICAL);
        activeExpandedPanel.setPadding(dp(6), dp(3), dp(5), dp(3));
        activeExpandedPanel.setVisibility(View.GONE);

        expandedReticleDrawable = new BracketReticleDrawable(coralDotColor, inkColor);
        View expandedReticle = createDrawableView(dp(20), expandedReticleDrawable);
        LinearLayout.LayoutParams expandedReticleLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        expandedReticleLp.setMarginEnd(dp(5));
        expandedReticle.setLayoutParams(expandedReticleLp);
        top.addView(expandedReticle);

        timerText = new TextView(context);
        timerText.setText(R.string.fiesta_pop_timer_init);
        timerText.setContentDescription(context.getString(
                R.string.fiesta_pop_cd_timer,
                context.getString(R.string.fiesta_pop_timer_init)));
        timerText.setTextColor(inkColor);
        timerText.setTextSize(12f);
        timerText.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        timerText.setPadding(0, 0, dp(6), 0);
        top.addView(timerText);

        pauseButton = new LinearLayout(context);
        pauseButton.setOrientation(LinearLayout.HORIZONTAL);
        pauseButton.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams pauseLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        pauseLp.setMarginEnd(dp(5));
        pauseButton.setLayoutParams(pauseLp);
        pauseButton.setClickable(true);
        pauseButton.setFocusable(true);
        pauseButtonBg = createActionTileBg(amberColor, inkColor);
        pauseButton.setBackground(pauseButtonBg);
        pauseResumeDrawable = new PauseResumeDrawable(inkColor);
        pauseButton.addView(createDrawableView(dp(22), pauseResumeDrawable));
        pauseButton.setOnClickListener(v -> {
            if (actionListener != null) {
                actionListener.onTogglePauseRequested();
            }
        });
        top.addView(pauseButton);

        LinearLayout screenshotButton = new LinearLayout(context);
        screenshotButton.setOrientation(LinearLayout.HORIZONTAL);
        screenshotButton.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams shotLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        shotLp.setMarginEnd(dp(5));
        screenshotButton.setLayoutParams(shotLp);
        screenshotButton.setClickable(true);
        screenshotButton.setFocusable(true);
        screenshotButton.setContentDescription(context.getString(R.string.fiesta_pop_cd_screenshot));
        screenshotButton.setBackground(createActionTileBg(panelColor, inkColor));
        screenshotButton.addView(createDrawableView(dp(22), new CameraShotDrawable(inkColor)));
        screenshotButton.setOnClickListener(v -> {
            setExpanded(false);
            if (actionListener != null) {
                actionListener.onScreenshotRequested();
            }
        });
        top.addView(screenshotButton);

        activeRestoreButton = new LinearLayout(context);
        activeRestoreButton.setOrientation(LinearLayout.HORIZONTAL);
        activeRestoreButton.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams activeRestoreLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        activeRestoreLp.setMarginEnd(dp(5));
        activeRestoreButton.setLayoutParams(activeRestoreLp);
        activeRestoreButton.setClickable(true);
        activeRestoreButton.setFocusable(true);
        activeRestoreButton.setContentDescription(context.getString(R.string.fiesta_pop_cd_restore));
        activeRestoreButton.setBackground(createActionTileBg(lilacColor, inkColor));
        activeRestoreButton.addView(createDrawableView(dp(22), new RestoreArrowDrawable(inkColor)));
        activeRestoreButton.setVisibility(boostActive ? View.VISIBLE : View.GONE);
        activeRestoreButton.setOnClickListener(v -> {
            setExpanded(false);
            if (actionListener != null) {
                actionListener.onRestoreBoostRequested();
            }
        });
        top.addView(activeRestoreButton);

        LinearLayout stopButton = new LinearLayout(context);
        stopButton.setOrientation(LinearLayout.HORIZONTAL);
        stopButton.setGravity(Gravity.CENTER);
        stopButton.setMinimumWidth(dp(72));
        stopButton.setPadding(dp(10), dp(6), dp(10), dp(6));
        stopButton.setClickable(true);
        stopButton.setFocusable(true);
        stopButton.setContentDescription(context.getString(R.string.fiesta_pop_cd_stop));
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48));
        stopLp.setMarginEnd(dp(5));
        stopButton.setLayoutParams(stopLp);
        stopButton.setBackground(createActionTileBg(coralStopColor, inkColor));

        View stopSquare = new View(context);
        GradientDrawable stopSquareBg = new GradientDrawable();
        stopSquareBg.setColor(inkColor);
        stopSquareBg.setCornerRadius(dp(2));
        stopSquare.setBackground(stopSquareBg);
        stopSquare.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams stopSquareLp = new LinearLayout.LayoutParams(dp(10), dp(10));
        stopSquareLp.setMarginEnd(dp(5));
        stopSquare.setLayoutParams(stopSquareLp);
        stopButton.addView(stopSquare);

        TextView stopLabel = new TextView(context);
        stopLabel.setText(R.string.fiesta_pop_stop_label);
        stopLabel.setTextColor(inkColor);
        stopLabel.setTextSize(12f);
        stopLabel.setTypeface(Typeface.DEFAULT_BOLD);
        stopLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        stopButton.addView(stopLabel);

        stopButton.setOnClickListener(v -> {
            if (actionListener != null) {
                actionListener.onStopRequested();
            }
        });
        TextView hide = new TextView(context);
        hide.setText(R.string.hide_icon);
        hide.setTextSize(13f);
        hide.setTypeface(Typeface.DEFAULT_BOLD);
        hide.setTextColor(inkColor);
        hide.setGravity(Gravity.CENTER);
        hide.setPadding(dp(8), 0, dp(8), 0);
        hide.setBackground(createActionTileBg(amberColor, inkColor));
        hide.setOnClickListener(v -> actionListener.onHideRequested());
        bottom.addView(hide, new LinearLayout.LayoutParams(0, dp(48), 1));
        bottom.addView(new View(context), dp(5), dp(1));
        bottom.addView(stopButton);
        bottom.addView(createCollapseButton(lilacColor));
        activeExpandedPanel.addView(top);
        activeExpandedPanel.addView(bottom, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        rootView.addView(activeExpandedPanel);
        attachDragAndTapHandler(collapsedBadge);
    }

    private LinearLayout createCollapseButton(int lilacColor) {
        LinearLayout collapseButton = new LinearLayout(context);
        collapseButton.setOrientation(LinearLayout.HORIZONTAL);
        collapseButton.setGravity(Gravity.CENTER);
        collapseButton.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        collapseButton.setClickable(true);
        collapseButton.setFocusable(true);
        collapseButton.setContentDescription(context.getString(R.string.fiesta_pop_cd_collapse));
        collapseButton.setBackground(createActionTileBg(lilacColor, inkColor));

        View collapseBar = new View(context);
        GradientDrawable collapseBarBg = new GradientDrawable();
        collapseBarBg.setColor(inkColor);
        collapseBarBg.setCornerRadius(dp(2));
        collapseBar.setBackground(collapseBarBg);
        collapseBar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        collapseBar.setLayoutParams(new LinearLayout.LayoutParams(dp(16), dp(3)));
        collapseButton.addView(collapseBar);

        collapseButton.setOnClickListener(v -> setExpanded(false));
        return collapseButton;
    }

    private LinearLayout createCloseButton() {
        LinearLayout closeButton = new LinearLayout(context);
        closeButton.setOrientation(LinearLayout.HORIZONTAL);
        closeButton.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48));
        lp.setMarginEnd(dp(5));
        closeButton.setLayoutParams(lp);
        closeButton.setClickable(true);
        closeButton.setFocusable(true);
        closeButton.setContentDescription(context.getString(R.string.fiesta_pop_cd_close));
        closeButton.setBackground(createActionTileBg(coralStopColor, inkColor));
        closeButton.addView(createDrawableView(dp(18), new CloseCrossDrawable(inkColor)));
        closeButton.setOnClickListener(v -> {
            if (actionListener != null) {
                actionListener.onDismissRequested();
            }
        });
        return closeButton;
    }

    private GradientDrawable createActionTileBg(int fillColor, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setStroke(dp(2), strokeColor);
        gd.setCornerRadius(dp(6));
        return gd;
    }

    private View createDrawableView(int sizePx, Drawable drawable) {
        View view = new View(context);
        view.setLayoutParams(new LinearLayout.LayoutParams(sizePx, sizePx));
        view.setBackground(drawable);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    void updateMicStatus() {
        applyStateVisuals();
        updateTimerText();
    }

    private int warningBadge() {
        return overlayState == OverlayState.RECORDING ? ScreenRecordingService.audioWarningBadge() : 0;
    }

    private void applyStateVisuals() {
        boolean isPaused = overlayState == OverlayState.PAUSED;
        int bullseye = overlayState == OverlayState.IDLE
                ? limeColor
                : (isPaused ? amberColor : coralDotColor);
        if (collapsedReticleDrawable != null) {
            collapsedReticleDrawable.setBullseyeColor(bullseye);
        }
        if (expandedReticleDrawable != null) {
            expandedReticleDrawable.setBullseyeColor(bullseye);
        }
        if (collapsedBadge != null) {
            int badge = warningBadge();
            collapsedBadge.getChildAt(0).setVisibility(badge == 0 ? View.VISIBLE : View.GONE);
            audioWarning.setVisibility(badge == 0 ? View.GONE : View.VISIBLE);
            if (badge != 0) audioWarning.setText(badge);
            String description = context.getString(overlayState == OverlayState.IDLE
                    ? R.string.fiesta_pop_cd_idle : R.string.fiesta_pop_cd_collapsed);
            collapsedBadge.setContentDescription(badge == 0 ? description
                    : description + ". " + context.getString(badge));
        }
        if (pauseButtonBg != null) {
            pauseButtonBg.setColor(isPaused ? limeColor : amberColor);
        }
        if (pauseResumeDrawable != null) {
            pauseResumeDrawable.setPaused(isPaused);
        }
        if (pauseButton != null) {
            pauseButton.setContentDescription(context.getString(
                    isPaused ? R.string.fiesta_pop_cd_resume : R.string.fiesta_pop_cd_pause));
        }
    }

    private void attachDragAndTapHandler(View handle) {
        final int touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        handle.setOnTouchListener(new View.OnTouchListener() {
            private int startX;
            private int startY;
            private float downRawX;
            private float downRawY;
            private boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (layoutParams == null || windowManager == null) {
                    return false;
                }
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = layoutParams.x;
                        startY = layoutParams.y;
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        dragging = false;
                        inDismissZone = false;
                        setWindowAlpha(1.0f);
                        handler.removeCallbacks(dimRunnable);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(event.getRawX() - downRawX);
                        int dy = Math.round(event.getRawY() - downRawY);
                        if (!dragging && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            dragging = true;
                            showDismissTarget();
                        }
                        if (dragging) {
                            layoutParams.x = startX + dx;
                            layoutParams.y = startY + dy;
                            clampPositionToScreen();
                            updateDismissTargetHighlight(event.getRawX(), event.getRawY());
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (dragging) {
                            updateDismissTargetHighlight(event.getRawX(), event.getRawY());
                        }
                        removeDismissTarget();
                        if (!dragging) {
                            inDismissZone = false;
                            v.performClick();
                            setExpanded(!expanded);
                        } else if (inDismissZone) {
                            inDismissZone = false;
                            if (actionListener != null) {
                                actionListener.onDismissRequested();
                            }
                        } else {
                            inDismissZone = false;
                            scheduleDim();
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        removeDismissTarget();
                        inDismissZone = false;
                        scheduleDim();
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void showDismissTarget() {
        if (!showing || windowManager == null || dismissView != null) {
            return;
        }
        dismissTargetDrawable = new DismissTargetDrawable(creamColor, coralStopColor, inkColor);
        TextView target = new TextView(context);
        target.setTextColor(inkColor);
        target.setGravity(Gravity.CENTER);
        target.setTextSize(12f);
        target.setTypeface(Typeface.DEFAULT_BOLD);
        if (overlayState != OverlayState.IDLE) {
            target.setText(R.string.fiesta_pop_stop_label);
            dismissTargetDrawable.showCross = false;
        }
        dismissView = target;
        dismissView.setBackground(dismissTargetDrawable);
        dismissView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        WindowManager.LayoutParams dLp = new WindowManager.LayoutParams(
                dp(DISMISS_TARGET_DP),
                dp(DISMISS_TARGET_DP),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        dLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        dLp.y = dp(DISMISS_BOTTOM_MARGIN_DP);
        try {
            windowManager.addView(dismissView, dLp);
        } catch (RuntimeException ignored) {
            dismissView = null;
            dismissTargetDrawable = null;
        }
    }

    private void updateDismissTargetHighlight(float rawX, float rawY) {
        if (rootView == null || layoutParams == null || dismissTargetDrawable == null) {
            return;
        }
        int hitRadiusPx = dp(DISMISS_HIT_RADIUS_DP);
        boolean nowInside;
        if (dismissView != null && dismissView.getWidth() > 0 && dismissView.getHeight() > 0) {
            int[] dismissLoc = new int[2];
            dismissView.getLocationOnScreen(dismissLoc);
            int targetCenterX = dismissLoc[0] + (dismissView.getWidth() / 2);
            int targetCenterY = dismissLoc[1] + (dismissView.getHeight() / 2);

            int[] floaterLoc = new int[2];
            rootView.getLocationOnScreen(floaterLoc);
            int floaterW = rootView.getWidth() > 0 ? rootView.getWidth() : dp(50);
            int floaterH = rootView.getHeight() > 0 ? rootView.getHeight() : dp(50);
            int floaterCenterX = floaterLoc[0] + (floaterW / 2);
            int floaterCenterY = floaterLoc[1] + (floaterH / 2);

            nowInside = isWithinDistance(floaterCenterX, floaterCenterY, targetCenterX, targetCenterY, hitRadiusPx)
                    || isWithinDistance(Math.round(rawX), Math.round(rawY), targetCenterX, targetCenterY, hitRadiusPx);
        } else {
            int[] screen = readScreenSize();
            nowInside = isInsideDismissZone(
                    Math.round(rawX),
                    Math.round(rawY),
                    screen[0],
                    screen[1],
                    dp(DISMISS_BOTTOM_MARGIN_DP),
                    dp(DISMISS_TARGET_DP),
                    hitRadiusPx);
        }
        if (nowInside != inDismissZone) {
            inDismissZone = nowInside;
            dismissTargetDrawable.setHighlighted(nowInside);
            if (dismissView != null) {
                float scale = nowInside ? 1.18f : 1.0f;
                dismissView.setScaleX(scale);
                dismissView.setScaleY(scale);
            }
            if (nowInside) {
                rootView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            }
        }
    }

    private void removeDismissTarget() {
        if (windowManager != null && dismissView != null) {
            try {
                windowManager.removeViewImmediate(dismissView);
            } catch (RuntimeException ignored) {
            }
        }
        dismissView = null;
        dismissTargetDrawable = null;
    }

    private void clampPositionToScreen() {
        if (!showing || rootView == null || layoutParams == null || windowManager == null) {
            return;
        }
        int[] screen = readScreenSize();
        int fallbackW = expanded
                ? dp(overlayState == OverlayState.IDLE
                        ? (boostActive ? 250 : 160)
                        : (boostActive ? 375 : 320))
                : dp(52);
        int viewW = rootView.getWidth() > 0 ? rootView.getWidth() : fallbackW;
        int viewH = rootView.getHeight() > 0 ? rootView.getHeight() : dp(expanded ? 58 : 52);
        int maxX = Math.max(0, screen[0] - viewW);
        int maxY = Math.max(0, screen[1] - viewH);
        layoutParams.x = Math.max(0, Math.min(maxX, layoutParams.x));
        layoutParams.y = Math.max(0, Math.min(maxY, layoutParams.y));
        try {
            windowManager.updateViewLayout(rootView, layoutParams);
        } catch (RuntimeException ignored) {
        }
    }

    private int[] readScreenSize() {
        if (windowManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Rect bounds = windowManager.getCurrentWindowMetrics().getBounds();
            if (bounds.width() > 0 && bounds.height() > 0) {
                return new int[] { bounds.width(), bounds.height() };
            }
        }
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        return new int[] { dm.widthPixels, dm.heightPixels };
    }

    private void setWindowAlpha(float alpha) {
        if (!showing || rootView == null || layoutParams == null || windowManager == null) {
            return;
        }
        if (Math.abs(currentWindowAlpha - alpha) < 0.01f) {
            return;
        }
        currentWindowAlpha = alpha;
        layoutParams.alpha = alpha;
        try {
            windowManager.updateViewLayout(rootView, layoutParams);
        } catch (RuntimeException ignored) {
        }
    }

    private void setExpanded(boolean expand) {
        expanded = expand;
        handler.removeCallbacks(dimRunnable);
        handler.removeCallbacks(autoCollapseRunnable);
        handler.removeCallbacks(timerRunnable);
        if (rootView == null) {
            return;
        }
        setWindowAlpha(1.0f);
        if (expanded) {
            collapsedBadge.setVisibility(View.GONE);
            if (overlayState == OverlayState.IDLE) {
                activeExpandedPanel.setVisibility(View.GONE);
                idleExpandedPanel.setVisibility(View.VISIBLE);
            } else {
                idleExpandedPanel.setVisibility(View.GONE);
                activeExpandedPanel.setVisibility(View.VISIBLE);
                updateTimerText();
                handler.postDelayed(timerRunnable, 1000L);
            }
            rootView.post(this::clampPositionToScreen);
            scheduleAutoCollapse();
        } else {
            idleExpandedPanel.setVisibility(View.GONE);
            activeExpandedPanel.setVisibility(View.GONE);
            collapsedBadge.setVisibility(View.VISIBLE);
            rootView.post(this::clampPositionToScreen);
            scheduleDim();
        }
    }

    private void scheduleAutoCollapse() {
        handler.removeCallbacks(autoCollapseRunnable);
        handler.postDelayed(autoCollapseRunnable, AUTO_COLLAPSE_MS);
    }

    private void scheduleDim() {
        handler.removeCallbacks(dimRunnable);
        handler.postDelayed(dimRunnable, DIM_DELAY_MS);
    }

    private void updateTimerText() {
        if (timerText == null) {
            return;
        }
        long elapsedSec = Math.max(0L, ScreenRecordingService.elapsedMs() / 1000L);
        long minutes = elapsedSec / 60L;
        long seconds = elapsedSec % 60L;
        String formatted = context.getString(R.string.fiesta_pop_timer_format, minutes, seconds);
        int badge = warningBadge();
        if (badge != 0) formatted += "\n" + context.getString(badge).replace('\n', ' ');
        timerText.setText(formatted);
        timerText.setContentDescription(context.getString(R.string.fiesta_pop_cd_timer, formatted));
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /**
     * Lower-center Neo-Brutalist circle + X icon drawn only while dragging the floater.
     */
    private static final class DismissTargetDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean showCross = true;
        private final Paint crossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int normalFill;
        private final int hotFill;

        DismissTargetDrawable(int normalFill, int hotFill, int inkColor) {
            this.normalFill = normalFill;
            this.hotFill = hotFill;

            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(normalFill);

            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setColor(inkColor);
            strokePaint.setStrokeWidth(2.6f);

            crossPaint.setStyle(Paint.Style.STROKE);
            crossPaint.setStrokeCap(Paint.Cap.ROUND);
            crossPaint.setColor(inkColor);
            crossPaint.setStrokeWidth(3.0f);
        }

        void setHighlighted(boolean highlighted) {
            fillPaint.setColor(highlighted ? hotFill : normalFill);
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) {
                return;
            }
            canvas.save();
            canvas.translate(b.left, b.top);
            canvas.scale(b.width() / 48f, b.height() / 48f);

            canvas.drawCircle(24f, 24f, 21f, fillPaint);
            canvas.drawCircle(24f, 24f, 21f, strokePaint);
            if (showCross) canvas.drawLine(17f, 17f, 31f, 31f, crossPaint);
            if (showCross) canvas.drawLine(31f, 17f, 17f, 31f, crossPaint);
            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) {
            fillPaint.setAlpha(alpha);
            strokePaint.setAlpha(alpha);
            crossPaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            strokePaint.setColorFilter(colorFilter);
            crossPaint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /**
     * Option B Corner Brackets [ + ] reticle on a 40x40 virtual canvas.
     */
    private static final class BracketReticleDrawable extends Drawable {
        private final Paint bracketPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        BracketReticleDrawable(int bullseyeColor, int inkColor) {
            bracketPaint.setStyle(Paint.Style.STROKE);
            bracketPaint.setStrokeCap(Paint.Cap.ROUND);
            bracketPaint.setStrokeJoin(Paint.Join.ROUND);
            bracketPaint.setColor(inkColor);
            bracketPaint.setStrokeWidth(3.6f);

            tickPaint.setStyle(Paint.Style.STROKE);
            tickPaint.setStrokeCap(Paint.Cap.ROUND);
            tickPaint.setColor(inkColor);
            tickPaint.setStrokeWidth(3.0f);

            dotFillPaint.setStyle(Paint.Style.FILL);
            dotFillPaint.setColor(bullseyeColor);

            dotStrokePaint.setStyle(Paint.Style.STROKE);
            dotStrokePaint.setColor(inkColor);
            dotStrokePaint.setStrokeWidth(2.4f);
        }

        void setBullseyeColor(int color) {
            dotFillPaint.setColor(color);
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) {
                return;
            }
            canvas.save();
            canvas.translate(b.left, b.top);
            canvas.scale(b.width() / 40f, b.height() / 40f);

            Path brackets = new Path();
            brackets.moveTo(4f, 11.5f);
            brackets.lineTo(4f, 4f);
            brackets.lineTo(11.5f, 4f);

            brackets.moveTo(28.5f, 4f);
            brackets.lineTo(36f, 4f);
            brackets.lineTo(36f, 11.5f);

            brackets.moveTo(36f, 28.5f);
            brackets.lineTo(36f, 36f);
            brackets.lineTo(28.5f, 36f);

            brackets.moveTo(11.5f, 36f);
            brackets.lineTo(4f, 36f);
            brackets.lineTo(4f, 28.5f);
            canvas.drawPath(brackets, bracketPaint);

            canvas.drawLine(20f, 6.5f, 20f, 12.2f, tickPaint);
            canvas.drawLine(20f, 27.8f, 20f, 33.5f, tickPaint);
            canvas.drawLine(6.5f, 20f, 12.2f, 20f, tickPaint);
            canvas.drawLine(27.8f, 20f, 33.5f, 20f, tickPaint);

            canvas.drawCircle(20f, 20f, 4.6f, dotFillPaint);
            canvas.drawCircle(20f, 20f, 4.6f, dotStrokePaint);
            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) {
            bracketPaint.setAlpha(alpha);
            tickPaint.setAlpha(alpha);
            dotFillPaint.setAlpha(alpha);
            dotStrokePaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            bracketPaint.setColorFilter(colorFilter);
            tickPaint.setColorFilter(colorFilter);
            dotFillPaint.setColorFilter(colorFilter);
            dotStrokePaint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /**
     * Draws bold ink Pause bars (||) or Resume triangle on a 24x24 canvas.
     */
    private static final class PauseResumeDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean isPaused = false;

        PauseResumeDrawable(int inkColor) {
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(inkColor);
        }

        void setPaused(boolean paused) {
            this.isPaused = paused;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) {
                return;
            }
            canvas.save();
            canvas.translate(b.left, b.top);
            canvas.scale(b.width() / 24f, b.height() / 24f);
            if (isPaused) {
                Path tri = new Path();
                tri.moveTo(7f, 4.5f);
                tri.lineTo(19.5f, 12f);
                tri.lineTo(7f, 19.5f);
                tri.close();
                canvas.drawPath(tri, fillPaint);
            } else {
                canvas.drawRoundRect(5.5f, 4.5f, 10f, 19.5f, 1.2f, 1.2f, fillPaint);
                canvas.drawRoundRect(14f, 4.5f, 18.5f, 19.5f, 1.2f, 1.2f, fillPaint);
            }
            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) {
            fillPaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /**
     * Draws a crisp camera viewfinder/screenshot icon on a 24x24 canvas.
     */
    private static final class CameraShotDrawable extends Drawable {
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        CameraShotDrawable(int inkColor) {
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            strokePaint.setColor(inkColor);
            strokePaint.setStrokeWidth(2.2f);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) {
                return;
            }
            canvas.save();
            canvas.translate(b.left, b.top);
            canvas.scale(b.width() / 24f, b.height() / 24f);

            Path body = new Path();
            body.moveTo(4.5f, 7f);
            body.lineTo(8f, 7f);
            body.lineTo(9.4f, 4.5f);
            body.lineTo(14.6f, 4.5f);
            body.lineTo(16f, 7f);
            body.lineTo(19.5f, 7f);
            body.cubicTo(20.6f, 7f, 21.5f, 7.9f, 21.5f, 9f);
            body.lineTo(21.5f, 17.5f);
            body.cubicTo(21.5f, 18.6f, 20.6f, 19.5f, 19.5f, 19.5f);
            body.lineTo(4.5f, 19.5f);
            body.cubicTo(3.4f, 19.5f, 2.5f, 18.6f, 2.5f, 17.5f);
            body.lineTo(2.5f, 9f);
            body.cubicTo(2.5f, 7.9f, 3.4f, 7f, 4.5f, 7f);
            body.close();
            canvas.drawPath(body, strokePaint);

            canvas.drawCircle(12f, 13.2f, 3.6f, strokePaint);
            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) {
            strokePaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            strokePaint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /**
     * Bold ink X glyph for dismissing the idle Pop Icon from its expanded panel.
     */
    private static final class CloseCrossDrawable extends Drawable {
        private final Paint crossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        CloseCrossDrawable(int inkColor) {
            crossPaint.setStyle(Paint.Style.STROKE);
            crossPaint.setStrokeCap(Paint.Cap.ROUND);
            crossPaint.setColor(inkColor);
            crossPaint.setStrokeWidth(2.8f);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) {
                return;
            }
            canvas.save();
            canvas.translate(b.left, b.top);
            canvas.scale(b.width() / 24f, b.height() / 24f);
            canvas.drawLine(6f, 6f, 18f, 18f, crossPaint);
            canvas.drawLine(18f, 6f, 6f, 18f, crossPaint);
            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) {
            crossPaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            crossPaint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /**
     * Counter-clockwise undo/restore arrow glyph on a 24x24 canvas.
     */
    private static final class RestoreArrowDrawable extends Drawable {
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        RestoreArrowDrawable(int inkColor) {
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            strokePaint.setColor(inkColor);
            strokePaint.setStrokeWidth(2.4f);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) {
                return;
            }
            canvas.save();
            canvas.translate(b.left, b.top);
            canvas.scale(b.width() / 24f, b.height() / 24f);

            Path arc = new Path();
            arc.moveTo(5.5f, 9f);
            arc.cubicTo(7.2f, 5.8f, 10.8f, 4.5f, 14.3f, 5.4f);
            arc.cubicTo(17.8f, 6.3f, 20f, 9.6f, 19.5f, 13.3f);
            arc.cubicTo(19f, 16.9f, 15.8f, 19.5f, 12f, 19.5f);
            arc.cubicTo(9.2f, 19.5f, 6.7f, 18f, 5.4f, 15.6f);
            canvas.drawPath(arc, strokePaint);

            Path head = new Path();
            head.moveTo(4.5f, 5.2f);
            head.lineTo(5.2f, 9.5f);
            head.lineTo(9.5f, 8.8f);
            canvas.drawPath(head, strokePaint);
            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) {
            strokePaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            strokePaint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
