package ph.taduwa.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Single-screen Fiesta Grid dashboard controller for TaDuwa:
 * Play Hub with Option B reticle art, 2x2 Device check grid with collapsible Device details,
 * collapsible Recording setup (mode, orientation, Audio preference row, Pop Icon),
 * and live Pause / Resume / Screenshot controls.
 */
public class MainActivity extends Activity implements ScreenRecordingService.RecordingStateListener {

    private static final int REQUEST_MEDIA_PROJECTION = 1001;
    private static final int REQUEST_POST_NOTIFICATIONS = 1002;
    private static final int REQUEST_RECORD_AUDIO = 1003;
    private static final String KEY_STUDIO_OPEN = "taduwa_studio_open";
    private static final String KEY_AUDIO_OPEN = "taduwa_audio_open";
    private static final String KEY_PENDING_RECORDING = "pending_recording";
    private static final String KEY_PENDING_GAME = "pending_game";
    private static final String KEY_NOTIFICATION_PROMPT = "notification_prompt_requested";

    private TextView tvHeaderStatusPill;
    private TextView tvReadyAdvisory;
    private TextView btnToggleStudio;
    private LinearLayout layoutStudioBody;
    private TextView btnToggleAudio;
    private LinearLayout layoutAudioBody;
    private Button btnModeBalanced;
    private Button btnModeAuto;
    private Button btnModeLightweight;
    private Button btnModeHighFps;
    private Button btnOrientLandscape;
    private Button btnOrientPortrait;
    private Button btnAudioGame;
    private Button btnAudioMic;
    private Button btnAudioMute;
    private Button btnTogglePopIcon;
    private Button btnSessionIcon;
    private TextView tvModeExplanation;
    private TextView tvSelectedProfile;
    private TextView tvRecordingStatus;
    private Button btnToggleRecording;
    private LinearLayout layoutActiveControls;
    private Button btnPauseResumeMain;
    private Button btnScreenshotMain;
    private TextView tvMlbbStatus;
    private Button btnLaunchMlbb;
    private Button btnRecordAndLaunch;
    private TextView btnOpenGameBoost;
    private TextView tvSelectedGame;
    private ImageView ivSelectedGameIcon;
    private TextView tvGamePresetSummary;
    private LinearLayout layoutGameChips;

    private GameHubStore gameHub;
    private GamePreset selectedGame;
    private GamePreset pendingRecording;
    private String pendingLaunchPackage;

    private SmartRecordingProfileSelector.Mode selectedMode = SmartRecordingProfileSelector.Mode.BALANCED_30;
    private SmartRecordingProfileSelector.AudioMode selectedAudioMode =
            SmartRecordingProfileSelector.AudioMode.GAME_AUDIO;
    private boolean preferLandscape = true;
    private boolean showPopIcon = true;
    private boolean studioOpen = false;
    private boolean audioOpen = false;
    private boolean selectedGameAvailable;
    private SmartRecordingProfileSelector.AndroidAvcEncoderChecker codecChecker;
    private SmartRecordingProfileSelector.RecordingProfile resolvedProfile;
    private boolean notificationPromptRequested = false;
    private PendingLaunch pendingLaunch;

    // Retain only the launch decision across rotation. Never retain the capture consent intent.
    private static final class PendingLaunch {
        final String game;
        final BoostLaunchWindow window;
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable timeout = this::tryLaunch;
        MainActivity owner;

        PendingLaunch(String game, long deadline) {
            this.game = game;
            window = new BoostLaunchWindow(android.os.SystemClock::elapsedRealtime,
                    Math.max(0L, deadline - android.os.SystemClock.elapsedRealtime()));
            main.postDelayed(timeout, window.remainingMs());
        }

        void tryLaunch() {
            MainActivity activity = owner;
            if (!window.claimWhenAttached(activity != null && !activity.isFinishing()
                    && !activity.isDestroyed() && !activity.isChangingConfigurations())) return;
            main.removeCallbacks(timeout);
            owner = null;
            activity.pendingLaunch = null;
            activity.syncRecordingButtons();
            if (!activity.gameHub.launchGame(activity, game)) activity.showUnavailableGame(game);
        }

        void start(MainActivity activity, Intent recording, long deadline) {
            if (recording != null) {
                window.waitForRecorder();
                recording.putExtra(RecordingRequest.DEADLINE, deadline);
                recording.putExtra(RecordingRequest.RECEIVER, new android.os.ResultReceiver(main) {
                    @Override protected void onReceiveResult(int code, Bundle data) {
                        window.recorderFinished();
                        tryLaunch();
                    }
                });
                try {
                    activity.startForegroundService(recording);
                } catch (RuntimeException ex) {
                    window.recorderFinished();
                    ScreenRecordingService.rememberFailure(activity);
                }
            }
            activity.boostManager.applyPreLaunchBoostIfEnabled(game,
                    activity.getString(recording == null ? R.string.btn_launch_mlbb : R.string.btn_record_and_launch),
                    window, () -> {
                window.boostFinished();
                tryLaunch();
            });
        }
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return pendingLaunch;
    }

    private ShizukuBoostManager boostManager;
    private final ShizukuBoostManager.StateListener shizukuStateListener = this::updateGameBoostBanner;
    private final ShizukuBoostManager.SessionListener boostSessionListener =
            (boostActive, autoRestoreEnabled) -> {
                if (boostManager != null) {
                    updateGameBoostBanner(boostManager.refreshState());
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        if (savedInstanceState != null) {
            studioOpen = savedInstanceState.getBoolean(KEY_STUDIO_OPEN, false);
            audioOpen = savedInstanceState.getBoolean(KEY_AUDIO_OPEN, false);
            pendingRecording = GamePreset.deserialize(savedInstanceState.getString(KEY_PENDING_RECORDING));
            pendingLaunchPackage = savedInstanceState.getString(KEY_PENDING_GAME);
            notificationPromptRequested = savedInstanceState.getBoolean(KEY_NOTIFICATION_PROMPT);
        }

        pendingLaunch = (PendingLaunch) getLastNonConfigurationInstance();
        applySystemBarInsetsTo(findViewById(R.id.layoutMainContent));
        bindViews();
        gameHub = GameHubStore.getInstance(this);
        showPopIcon = ScreenRecordingService.loadShowPopIconPref(this);
        boostManager = ShizukuBoostManager.getInstance(this);
        boostManager.ensureInitialized();

        wireListeners();
        ScreenRecordingService.setListener(this);
        refreshGameSelection();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(KEY_STUDIO_OPEN, studioOpen);
        outState.putBoolean(KEY_AUDIO_OPEN, audioOpen);
        outState.putString(KEY_PENDING_RECORDING, pendingRecording == null ? null : pendingRecording.serialize());
        outState.putString(KEY_PENDING_GAME, pendingLaunchPackage);
        outState.putBoolean(KEY_NOTIFICATION_PROMPT, notificationPromptRequested);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ScreenRecordingService.setListener(this);
        boostManager.addStateListener(shizukuStateListener);
        boostManager.addSessionListener(boostSessionListener);
        boostManager.evaluateAutoRestoreNow();
        if (pendingLaunch != null) {
            pendingLaunch.owner = this;
            pendingLaunch.tryLaunch();
            return;
        }
        refreshGameSelection();
        if (gameHub.consumeThermalAdvice(selectedGame.packageName)) {
            tvGamePresetSummary.append("\n" + getString(R.string.thermal_advice));
        }
        if (ScreenRecordingService.consumeFailure(this)) {
            tvRecordingStatus.setText(R.string.recording_start_failed);
        } else if (!ScreenRecordingService.isCaptureBusy()) {
            showSavedAudioWarning();
        }
        String outcome = boostManager.consumeOutcome();
        if (!outcome.isEmpty()) tvGamePresetSummary.append("\n" + outcome);
    }

    @Override
    protected void onPause() {
        if (pendingLaunch != null) pendingLaunch.owner = null;
        if (boostManager != null) {
            boostManager.removeStateListener(shizukuStateListener);
            boostManager.removeSessionListener(boostSessionListener);
        }
        super.onPause();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && ScreenRecordingService.isRecordingActive()) {
            resolvedProfile = null;
        }
    }

    @Override
    protected void onDestroy() {
        ScreenRecordingService.setListener(null);
        if (boostManager != null) {
            boostManager.removeStateListener(shizukuStateListener);
            boostManager.removeSessionListener(boostSessionListener);
        }
        super.onDestroy();
    }

    static void applySystemBarInsetsTo(View contentView) {
        if (contentView == null) {
            return;
        }
        final int baseLeft = contentView.getPaddingStart();
        final int baseTop = contentView.getPaddingTop();
        final int baseRight = contentView.getPaddingEnd();
        final int baseBottom = contentView.getPaddingBottom();
        contentView.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPaddingRelative(
                        baseLeft + bars.left,
                        baseTop + bars.top,
                        baseRight + bars.right,
                        baseBottom + bars.bottom);
            } else {
                applyLegacyWindowInsets(v, insets, baseLeft, baseTop, baseRight, baseBottom);
            }
            return insets;
        });
        contentView.requestApplyInsets();
    }

    @SuppressWarnings("deprecation")
    private static void applyLegacyWindowInsets(
            View v, WindowInsets insets, int baseLeft, int baseTop, int baseRight, int baseBottom) {
        v.setPadding(
                baseLeft + insets.getSystemWindowInsetLeft(),
                baseTop + insets.getSystemWindowInsetTop(),
                baseRight + insets.getSystemWindowInsetRight(),
                baseBottom + insets.getSystemWindowInsetBottom());
    }

    private void bindViews() {
        tvHeaderStatusPill = findViewById(R.id.tvHeaderStatusPill);
        tvReadyAdvisory = findViewById(R.id.tvReadyAdvisory);
        btnToggleStudio = findViewById(R.id.btnToggleStudio);
        layoutStudioBody = findViewById(R.id.layoutStudioBody);
        btnToggleAudio = findViewById(R.id.btnToggleAudio);
        layoutAudioBody = findViewById(R.id.layoutAudioBody);
        btnModeBalanced = findViewById(R.id.btnModeBalanced);
        btnModeAuto = findViewById(R.id.btnModeAuto);
        btnModeLightweight = findViewById(R.id.btnModeLightweight);
        btnModeHighFps = findViewById(R.id.btnModeHighFps);
        btnOrientLandscape = findViewById(R.id.btnOrientLandscape);
        btnOrientPortrait = findViewById(R.id.btnOrientPortrait);
        btnAudioGame = findViewById(R.id.btnAudioGame);
        btnAudioMic = findViewById(R.id.btnAudioMic);
        btnAudioMute = findViewById(R.id.btnAudioMute);
        btnSessionIcon = findViewById(R.id.btnSessionIcon);
        btnSessionIcon.setOnClickListener(v -> sendServiceAction(ScreenRecordingService.wantsIcon()
                ? ScreenRecordingService.ACTION_HIDE_ICON : ScreenRecordingService.ACTION_SHOW_ICON));
        btnTogglePopIcon = findViewById(R.id.btnTogglePopIcon);
        tvModeExplanation = findViewById(R.id.tvModeExplanation);
        tvSelectedProfile = findViewById(R.id.tvSelectedProfile);
        tvRecordingStatus = findViewById(R.id.tvRecordingStatus);
        btnToggleRecording = findViewById(R.id.btnToggleRecording);
        layoutActiveControls = findViewById(R.id.layoutActiveControls);
        btnPauseResumeMain = findViewById(R.id.btnPauseResumeMain);
        btnScreenshotMain = findViewById(R.id.btnScreenshotMain);
        tvMlbbStatus = findViewById(R.id.tvMlbbStatus);
        btnLaunchMlbb = findViewById(R.id.btnLaunchMlbb);
        btnRecordAndLaunch = findViewById(R.id.btnRecordAndLaunch);
        btnOpenGameBoost = findViewById(R.id.btnOpenGameBoost);
        tvSelectedGame = findViewById(R.id.tvSelectedGame);
        ivSelectedGameIcon = findViewById(R.id.ivSelectedGameIcon);
        tvGamePresetSummary = findViewById(R.id.tvGamePresetSummary);
        layoutGameChips = findViewById(R.id.layoutGameChips);
    }

    private void wireListeners() {
        btnOpenGameBoost.setOnClickListener(v -> startActivity(new Intent(this, GameBoostActivity.class)
                .putExtra(GameBoostActivity.EXTRA_GAME_PACKAGE, selectedGame.packageName)));
        findViewById(R.id.btnAddGames).setOnClickListener(v -> showGamePicker());
        btnToggleStudio.setOnClickListener(v -> {
            studioOpen = !studioOpen;
            updateStudioDrawerUi();
        });

        btnToggleAudio.setOnClickListener(v -> {
            audioOpen = !audioOpen;
            updateAudioDisclosureUi();
        });

        btnModeBalanced.setOnClickListener(v -> selectMode(SmartRecordingProfileSelector.Mode.BALANCED_30));
        btnModeAuto.setOnClickListener(v -> selectMode(SmartRecordingProfileSelector.Mode.AUTO));
        btnModeLightweight.setOnClickListener(v -> selectMode(SmartRecordingProfileSelector.Mode.LIGHTWEIGHT));
        btnModeHighFps.setOnClickListener(v -> selectMode(SmartRecordingProfileSelector.Mode.HIGH_FPS));
        btnOrientLandscape.setOnClickListener(v -> selectOrientation(true));
        btnOrientPortrait.setOnClickListener(v -> selectOrientation(false));
        btnAudioGame.setOnClickListener(v -> selectAudioMode(SmartRecordingProfileSelector.AudioMode.GAME_AUDIO));
        btnAudioMic.setOnClickListener(v -> selectAudioMode(SmartRecordingProfileSelector.AudioMode.MIC));
        btnAudioMute.setOnClickListener(v -> selectAudioMode(SmartRecordingProfileSelector.AudioMode.MUTE));
        btnTogglePopIcon.setOnClickListener(v -> handlePopIconToggleClick());

        btnToggleRecording.setOnClickListener(v -> {
            if (ScreenRecordingService.isRecordingActive()) {
                stopRecordingService();
            } else {
                startRecordingRequest(false);
            }
        });

        btnPauseResumeMain.setOnClickListener(v -> sendServiceAction(ScreenRecordingService.ACTION_TOGGLE_PAUSE));
        btnScreenshotMain.setOnClickListener(v -> sendServiceAction(ScreenRecordingService.ACTION_SCREENSHOT));

        findViewById(R.id.btnLive).setOnClickListener(v ->
                startActivity(new Intent(this, LiveSetupActivity.class)));
        btnLaunchMlbb.setOnClickListener(v -> launchGameWithFeedback(selectedGame.packageName));
        btnRecordAndLaunch.setOnClickListener(v -> {
            if (ScreenRecordingService.isRecordingActive()) {
                stopRecordingService();
                return;
            }
            startRecordingRequest(selectedGameAvailable);
        });
    }

    private void refreshGameSelection() {
        selectedGame = gameHub.getSelectedGame();
        selectedMode = selectedGame.recordingMode;
        selectedAudioMode = selectedGame.audioMode;
        preferLandscape = selectedGame.preferLandscape;
        tvSelectedGame.setText(selectedGame.displayName);
        ivSelectedGameIcon.setImageDrawable(loadGameIcon(selectedGame.packageName));
        int chipCount = layoutGameChips.getChildCount() - 1;
        if (chipCount > 0) {
            layoutGameChips.removeViews(1, chipCount);
        }
        for (GamePreset game : gameHub.getHubGames()) {
            Button chip = (Button) getLayoutInflater().inflate(R.layout.item_play_hub_game, layoutGameChips, false);
            chip.setText(game.displayName);
            boolean selected = selectedGame.packageName.equals(game.packageName);
            chip.setSelected(selected);
            Drawable icon = loadGameIcon(game.packageName).mutate();
            int iconSize = Math.round(24 * getResources().getDisplayMetrics().density);
            icon.setBounds(0, 0, iconSize, iconSize);
            chip.setCompoundDrawablesRelative(icon, null, null, null);
            chip.setOnClickListener(v -> {
                gameHub.setSelectedPackage(game.packageName);
                refreshGameSelection();
            });
            layoutGameChips.addView(chip);
        }
        updateGameBoostBanner(boostManager.refreshState());
        if (pendingLaunch == null) refreshRecordingProfile();
        else {
            selectedGameAvailable = gameHub.isPackageInstalled(selectedGame.packageName);
            syncRecordingButtons();
        }
    }

    private Drawable loadGameIcon(String packageName) {
        PackageManager pm = getPackageManager();
        try {
            Drawable icon = pm.getApplicationIcon(packageName);
            if (icon != null && (Build.VERSION.SDK_INT < Build.VERSION_CODES.R
                    || !pm.isDefaultApplicationIcon(icon))) {
                return icon;
            }
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            // A saved game can be uninstalled or unavailable to the current user.
        }
        return getDrawable(R.drawable.ic_game_fallback);
    }

    private void showGamePicker() {
        List<GameHubStore.DiscoveredApp> apps = gameHub.discoverLaunchableApps(false);
        Set<String> discovered = new HashSet<>();
        for (GameHubStore.DiscoveredApp app : apps) {
            discovered.add(app.packageName);
        }
        Set<String> saved = new HashSet<>();
        for (GamePreset game : gameHub.getHubGames()) {
            saved.add(game.packageName);
            if (!discovered.contains(game.packageName)) {
                apps.add(new GameHubStore.DiscoveredApp(game.packageName, game.displayName, true));
            }
        }
        boolean[] checked = new boolean[apps.size()];
        String[] labels = new String[apps.size()];
        for (int i = 0; i < apps.size(); i++) {
            GameHubStore.DiscoveredApp app = apps.get(i);
            labels[i] = app.label;
            checked[i] = saved.contains(app.packageName);
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.hub_choose_games)
                .setMultiChoiceItems(labels, checked, (dialog, index, enabled) -> checked[index] = enabled)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, ignored) -> {
                    List<GameHubStore.DiscoveredApp> chosen = new ArrayList<>();
                    for (int i = 0; i < apps.size(); i++) {
                        if (checked[i]) {
                            chosen.add(apps.get(i));
                        }
                    }
                    gameHub.setHubGames(chosen);
                    refreshGameSelection();
                })
                .show();
    }

    private void updateGamePresetSummary() {
        tvGamePresetSummary.setText(getString(R.string.hub_preset_summary,
                resolvedProfile.formatSummary(),
                getString(GameBoostActivity.profileShortLabelRes(selectedGame.boostProfile)),
                getString(selectedGame.shouldAutoApplyBoostOnLaunch() ? R.string.hub_preset_on : R.string.hub_preset_off)));
    }

    private void refreshRecordingProfile() {
        SmartRecordingProfileSelector.DeviceSnapshot snapshot =
                RecordingDeviceState.collect(this, preferLandscape);
        if (codecChecker == null) {
            codecChecker = new SmartRecordingProfileSelector.AndroidAvcEncoderChecker();
        }
        resolvedProfile = SmartRecordingProfileSelector.selectForAudio(
                selectedMode, snapshot, codecChecker, selectedAudioMode);

        if (resolvedProfile.safetyOverrideTriggered) {
            tvReadyAdvisory.setText(getString(R.string.safety_override_note, resolvedProfile.decisionReason));
            tvReadyAdvisory.setVisibility(View.VISIBLE);
        } else {
            tvReadyAdvisory.setVisibility(View.GONE);
        }

        tvSelectedProfile.setText(getString(
                R.string.target_profile_format,
                resolvedProfile.formatSummary(),
                SmartRecordingProfileSelector.formatAudioLabel(selectedAudioMode),
                resolvedProfile.hardwareVerified ? resolvedProfile.inspectedCodecName
                        : getString(selectedAudioMode == SmartRecordingProfileSelector.AudioMode.GAME_AUDIO
                                ? R.string.recording_unverified : R.string.recording_system_encoder)));
        updateGamePresetSummary();

        selectedGameAvailable = gameHub.isPackageInstalled(selectedGame.packageName);
        if (selectedGameAvailable) {
            tvMlbbStatus.setVisibility(View.GONE);
        } else {
            tvMlbbStatus.setText(getString(R.string.hub_game_unavailable, selectedGame.displayName));
            tvMlbbStatus.setVisibility(View.VISIBLE);
        }
        updateControlButtons();
        syncRecordingButtons();
    }

    private void selectMode(SmartRecordingProfileSelector.Mode mode) {
        selectedMode = mode;
        persistPreferences();
        refreshRecordingProfile();
    }

    private void selectOrientation(boolean landscape) {
        preferLandscape = landscape;
        persistPreferences();
        refreshRecordingProfile();
    }

    private void selectAudioMode(SmartRecordingProfileSelector.AudioMode audioMode) {
        selectedAudioMode = audioMode;
        persistPreferences();
        refreshRecordingProfile();
    }

    private void handlePopIconToggleClick() {
        if (!Settings.canDrawOverlays(this)) {
            showPopIcon = true;
            ScreenRecordingService.saveShowPopIconPref(this, showPopIcon);
            Intent intent = new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
            return;
        }
        showPopIcon = !showPopIcon;
        ScreenRecordingService.saveShowPopIconPref(this, showPopIcon);
        if (!showPopIcon && FloatingOverlayService.isOverlayVisible()) {
            FloatingOverlayService.sendOverlayCommand(this, FloatingOverlayService.ACTION_DISMISS);
        }
        updateControlButtons();
    }

    private void persistPreferences() {
        selectedGame = gameHub.getPreset(selectedGame.packageName)
                .withRecordingSettings(selectedMode, preferLandscape, selectedAudioMode);
        gameHub.savePreset(selectedGame);
    }

    private void updateControlButtons() {
        applySelectableButtonStyle(btnModeBalanced, selectedMode == SmartRecordingProfileSelector.Mode.BALANCED_30);
        applySelectableButtonStyle(btnModeAuto, selectedMode == SmartRecordingProfileSelector.Mode.AUTO);
        applySelectableButtonStyle(
                btnModeLightweight, selectedMode == SmartRecordingProfileSelector.Mode.LIGHTWEIGHT);
        applySelectableButtonStyle(btnModeHighFps, selectedMode == SmartRecordingProfileSelector.Mode.HIGH_FPS);
        applySelectableButtonStyle(btnOrientLandscape, preferLandscape);
        applySelectableButtonStyle(btnOrientPortrait, !preferLandscape);
        applySelectableButtonStyle(
                btnAudioGame, selectedAudioMode == SmartRecordingProfileSelector.AudioMode.GAME_AUDIO);
        applySelectableButtonStyle(btnAudioMic, selectedAudioMode == SmartRecordingProfileSelector.AudioMode.MIC);
        applySelectableButtonStyle(btnAudioMute, selectedAudioMode == SmartRecordingProfileSelector.AudioMode.MUTE);

        boolean canOverlay = Settings.canDrawOverlays(this);
        if (!canOverlay && showPopIcon) {
            btnTogglePopIcon.setText(R.string.pop_icon_needs_permission);
            applySelectableButtonStyle(btnTogglePopIcon, false);
        } else {
            btnTogglePopIcon.setText(showPopIcon ? R.string.pop_icon_on : R.string.pop_icon_off);
            applySelectableButtonStyle(btnTogglePopIcon, showPopIcon);
        }

        switch (selectedMode) {
            case BALANCED_30:
                tvModeExplanation.setText(R.string.mode_balanced_note);
                break;
            case LIGHTWEIGHT:
                tvModeExplanation.setText(R.string.mode_lightweight_note);
                break;
            case HIGH_FPS:
                tvModeExplanation.setText(R.string.mode_high_fps_note);
                break;
            case AUTO:
            default:
                tvModeExplanation.setText(R.string.mode_auto_note);
                break;
        }
        updateStudioDrawerUi();
        updateAudioDisclosureUi();
    }

    private void updateAudioDisclosureUi() {
        int audioLabelRes;
        switch (selectedAudioMode) {
            case GAME_AUDIO:
                audioLabelRes = R.string.audio_game;
                break;
            case MIC:
                audioLabelRes = R.string.audio_mic;
                break;
            case MUTE:
            default:
                audioLabelRes = R.string.audio_mute;
                break;
        }
        btnToggleAudio.setText(getString(
                audioOpen ? R.string.audio_row_open : R.string.audio_row_closed,
                getString(audioLabelRes)));
        layoutAudioBody.setVisibility(audioOpen ? View.VISIBLE : View.GONE);
    }

    private void updateStudioDrawerUi() {
        SmartRecordingProfileSelector.Mode displayMode =
                resolvedProfile != null ? resolvedProfile.appliedMode : selectedMode;
        String modeLabel;
        switch (displayMode) {
            case BALANCED_30:
                modeLabel = getString(R.string.mode_balanced_30);
                break;
            case LIGHTWEIGHT:
                modeLabel = getString(R.string.mode_lightweight);
                break;
            case HIGH_FPS:
                modeLabel = getString(R.string.mode_high_fps);
                break;
            case AUTO:
            default:
                modeLabel = getString(R.string.mode_auto);
                break;
        }
        btnToggleStudio.setText(getString(
                studioOpen ? R.string.studio_summary_open : R.string.studio_summary_closed,
                getString(R.string.section_recording_title),
                modeLabel));
        layoutStudioBody.setVisibility(studioOpen ? View.VISIBLE : View.GONE);
    }

    private void updateHeaderStatusPill() {
        int fillColorRes;
        if (ScreenRecordingService.isRecordingActive()) {
            if (ScreenRecordingService.isRecordingPaused()) {
                tvHeaderStatusPill.setText(R.string.status_pill_paused);
                fillColorRes = R.color.fiesta_warning;
            } else {
                tvHeaderStatusPill.setText(R.string.status_pill_recording);
                fillColorRes = R.color.fiesta_record;
            }
        } else if (resolvedProfile != null && resolvedProfile.safetyOverrideTriggered) {
            tvHeaderStatusPill.setText(R.string.status_pill_warm);
            fillColorRes = R.color.fiesta_warning;
        } else {
            tvHeaderStatusPill.setText(R.string.status_pill_ready);
            fillColorRes = R.color.fiesta_accent;
        }
        tvHeaderStatusPill.setTextColor(getColor(R.color.fiesta_ink));
        Drawable bg = tvHeaderStatusPill.getBackground();
        if (bg instanceof GradientDrawable) {
            ((GradientDrawable) bg.mutate()).setColor(getColor(fillColorRes));
        }
    }

    private void applySelectableButtonStyle(Button button, boolean selected) {
        styleSelectableButton(button, selected);
    }

    static void styleSelectableButton(Button button, boolean selected) {
        button.setBackgroundResource(selected ? R.drawable.bg_mode_selected : R.drawable.bg_mode_unselected);
        button.setTextColor(button.getContext().getColor(selected ? R.color.fiesta_panel : R.color.fiesta_ink));
    }

    private void updateGameBoostBanner(ShizukuBoostManager.ShizukuState state) {
        if (btnOpenGameBoost == null) {
            return;
        }
        if (boostManager != null && boostManager.isBoostActive()) {
            btnOpenGameBoost.setText(getString(boostManager.isRestorePending()
                    ? R.string.boost_home_restore_pending : R.string.boost_home_active_game,
                    boostManager.getBoostedLabel()));
            return;
        }
        switch (state) {
            case NOT_RUNNING:
                btnOpenGameBoost.setText(R.string.boost_home_not_running);
                break;
            case PERMISSION_NEEDED:
                btnOpenGameBoost.setText(R.string.boost_home_permission);
                break;
            case CONNECTING:
            case READY:
                String profileLabel = getString(
                        GameBoostActivity.profileShortLabelRes(selectedGame.boostProfile));
                btnOpenGameBoost.setText(getString(R.string.boost_home_ready, profileLabel));
                break;
            case NOT_INSTALLED:
            default:
                btnOpenGameBoost.setText(R.string.boost_home_setup);
                break;
        }
    }

    private GradientDrawable createFiestaActionDrawable(int fillColorRes) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(getColor(fillColorRes));
        gd.setStroke(Math.round(2f * getResources().getDisplayMetrics().density), getColor(R.color.fiesta_ink));
        gd.setCornerRadius(6f * getResources().getDisplayMetrics().density);
        return gd;
    }

    private void startRecordingRequest(boolean launchGame) {
        if (pendingRecording == null && pendingLaunch == null && !ScreenRecordingService.isCaptureBusy()) {
            pendingRecording = selectedGame;
            pendingLaunchPackage = launchGame ? selectedGame.packageName : null;
            beginRecordingConsentFlow();
        }
    }

    private void beginRecordingConsentFlow() {
        if (pendingRecording == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !notificationPromptRequested
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            notificationPromptRequested = true;
            requestPermissions(
                    new String[] { Manifest.permission.POST_NOTIFICATIONS },
                    REQUEST_POST_NOTIFICATIONS);
            return;
        }
        if (pendingRecording.audioMode != SmartRecordingProfileSelector.AudioMode.MUTE
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { Manifest.permission.RECORD_AUDIO }, REQUEST_RECORD_AUDIO);
            return;
        }
        requestFreshScreenCaptureConsent();
    }

    private void requestFreshScreenCaptureConsent() {
        MediaProjectionManager projectionManager = getSystemService(MediaProjectionManager.class);
        if (projectionManager == null) {
            clearRecordingRequest();
            tvRecordingStatus.setText(getString(R.string.recording_error, "MediaProjection unavailable"));
            return;
        }
        try {
            startActivityForResult(projectionManager.createScreenCaptureIntent(), REQUEST_MEDIA_PROJECTION);
        } catch (RuntimeException ex) {
            clearRecordingRequest();
            tvRecordingStatus.setText(getString(R.string.recording_error, ex.getMessage()));
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (pendingRecording == null) {
            return;
        }
        if (requestCode == REQUEST_POST_NOTIFICATIONS) {
            beginRecordingConsentFlow();
        } else if (requestCode == REQUEST_RECORD_AUDIO) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (!granted) {
                tvRecordingStatus.setText(R.string.recording_audio_denied_fallback);
            }
            requestFreshScreenCaptureConsent();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_MEDIA_PROJECTION || pendingRecording == null) {
            return;
        }
        GamePreset preset = pendingRecording;
        String launchPackage = pendingLaunchPackage;
        clearRecordingRequest();
        if (resultCode != RESULT_OK || data == null) {
            tvRecordingStatus.setText(R.string.recording_permission_denied);
            return;
        }

        long deadline = android.os.SystemClock.elapsedRealtime() + ShizukuBoostManager.PRE_LAUNCH_TIMEOUT_MS;
        Intent startIntent = RecordingRequest.create(this, resultCode, data, preset, showPopIcon);
        if (launchPackage != null) {
            codecChecker = null;
            resolvedProfile = null;
            launchGameWithFeedback(launchPackage, startIntent, deadline);
        } else {
            try {
                startForegroundService(startIntent);
            } catch (RuntimeException ex) {
                tvRecordingStatus.setText(R.string.recording_start_failed);
            }
        }
    }

    private void clearRecordingRequest() {
        pendingRecording = null;
        pendingLaunchPackage = null;
    }


    private void stopRecordingService() {
        sendServiceAction(ScreenRecordingService.ACTION_STOP);
    }

    private void sendServiceAction(String action) {
        Intent intent = new Intent(this, ScreenRecordingService.class);
        intent.setAction(action);
        try {
            startService(intent);
        } catch (RuntimeException ignored) {
        }
    }

    private void launchGameWithFeedback(String packageName) {
        launchGameWithFeedback(packageName, null,
                android.os.SystemClock.elapsedRealtime() + ShizukuBoostManager.PRE_LAUNCH_TIMEOUT_MS);
    }

    private void launchGameWithFeedback(String packageName, Intent recording, long deadline) {
        if (pendingLaunch != null) {
            return;
        }
        if (!gameHub.isPackageInstalled(packageName)) {
            showUnavailableGame(packageName);
            return;
        }
        pendingLaunch = new PendingLaunch(packageName, deadline);
        // Record & Play starts from onActivityResult before the next onResume.
        if (recording == null) pendingLaunch.owner = this;
        syncRecordingButtons();
        pendingLaunch.start(this, recording, deadline);
    }

    private void showUnavailableGame(String packageName) {
        tvMlbbStatus.setText(getString(R.string.hub_game_unavailable, gameHub.getPreset(packageName).displayName));
        tvMlbbStatus.setVisibility(View.VISIBLE);
        if (selectedGame.packageName.equals(packageName)) {
            selectedGameAvailable = false;
            syncRecordingButtons();
        }
    }


    private void syncRecordingButtons() {
        boolean active = ScreenRecordingService.isRecordingActive();
        boolean paused = active && ScreenRecordingService.isRecordingPaused();

        if (active) {
            btnRecordAndLaunch.setBackgroundResource(R.drawable.bg_button_stop);
            btnRecordAndLaunch.setText(R.string.btn_stop_recording);
        } else {
            btnRecordAndLaunch.setBackgroundResource(R.drawable.bg_button_primary);
            btnRecordAndLaunch.setText(selectedGameAvailable
                    ? R.string.btn_record_and_launch
                    : R.string.btn_record_only_missing);
        }

        btnLaunchMlbb.setEnabled(selectedGameAvailable && pendingLaunch == null);
        if (!selectedGameAvailable) {
            btnLaunchMlbb.setText(R.string.btn_play_only_unavailable);
        } else {
            btnLaunchMlbb.setText(active
                    ? getString(R.string.btn_return_game, selectedGame.displayName)
                    : getString(R.string.btn_launch_mlbb));
        }
        btnLaunchMlbb.setTextColor(getColor(selectedGameAvailable ? R.color.fiesta_ink : R.color.fiesta_muted));
        btnLaunchMlbb.setAlpha(selectedGameAvailable ? 1.0f : 0.6f);

        layoutActiveControls.setVisibility(active ? View.VISIBLE : View.GONE);
        boolean live = LiveService.busy();
        Button liveButton = findViewById(R.id.btnLive);
        liveButton.setEnabled(!active && pendingLaunch == null);
        liveButton.setText(live ? R.string.live_controls : R.string.live_setup);
        btnRecordAndLaunch.setEnabled(!live && pendingLaunch == null);
        btnTogglePopIcon.setEnabled(!active && !live);
        btnSessionIcon.setVisibility(active && Settings.canDrawOverlays(this) ? View.VISIBLE : View.GONE);
        btnSessionIcon.setText(ScreenRecordingService.wantsIcon() ? R.string.hide_icon : R.string.show_icon);
        if (active) {
            btnPauseResumeMain.setText(paused ? R.string.btn_resume_recording : R.string.btn_pause_recording);
            btnPauseResumeMain.setBackground(createFiestaActionDrawable(
                    paused ? R.color.fiesta_accent : R.color.fiesta_warning));
            tvRecordingStatus.setText(getString(
                    paused ? R.string.recording_paused : R.string.recording_active,
                    ScreenRecordingService.getActiveWidth(),
                    ScreenRecordingService.getActiveHeight(),
                    ScreenRecordingService.getActiveFps()));
            int status = ScreenRecordingService.micStatusText();
            if (!paused && status != 0) tvRecordingStatus.append("\n" + getString(status));
        }

        btnToggleRecording.setText(active ? R.string.btn_stop_recording : R.string.btn_start_recording);
        btnToggleRecording.setBackgroundResource(active ? R.drawable.bg_button_stop : R.drawable.bg_mode_unselected);
        updateHeaderStatusPill();
    }

    @Override
    public void onRecordingStarted(int width, int height, int fps) {
        syncRecordingButtons();
    }

    @Override
    public void onRecordingControlsChanged() {
        syncRecordingButtons();
    }

    @Override
    public void onRecordingPausedChanged(boolean paused) {
        syncRecordingButtons();
    }

    @Override
    public void onRecordingStopped(String savedDisplayName, boolean stoppedExternally) {
        syncRecordingButtons();
        if (savedDisplayName == null) {
            tvRecordingStatus.setText(R.string.recording_not_saved);
        } else if (stoppedExternally) {
            tvRecordingStatus.setText(R.string.recording_stopped_external);
        } else {
            tvRecordingStatus.setText(getString(R.string.recording_stopped_saved, savedDisplayName));
        }
        if (savedDisplayName != null && hasWindowFocus()) showSavedAudioWarning();
    }

    private void showSavedAudioWarning() {
        String warning = ScreenRecordingService.consumeSavedAudioWarning(this);
        if (warning != null) tvRecordingStatus.setText(warning);
    }

    @Override
    public void onRecordingFailed(String message) {
        syncRecordingButtons();
        tvRecordingStatus.setText(getString(R.string.recording_error, message));
    }
}
