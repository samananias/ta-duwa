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
import android.text.TextUtils;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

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
    private static final int REQUEST_DETECTION_NOTIFICATIONS = 1004;
    private static final String KEY_STUDIO_OPEN = "taduwa_studio_open";
    private static final String KEY_DEVICE_DETAILS_OPEN = "taduwa_device_details_open";
    private static final String KEY_AUDIO_OPEN = "taduwa_audio_open";
    private static final String KEY_PENDING_RECORDING = "pending_recording";
    private static final String KEY_PENDING_GAME = "pending_game";
    private static final String KEY_NOTIFICATION_PROMPT = "notification_prompt_requested";

    private TextView tvHeaderStatusPill;
    private TextView tvReadyRam;
    private TextView tvReadyThermal;
    private TextView tvReadyDisplay;
    private TextView tvReadyNetwork;
    private TextView tvReadyAdvisory;
    private TextView btnToggleDeviceDetails;
    private LinearLayout layoutDeviceDetailsBody;
    private TextView tvConnectionResult;
    private Button btnCheckConnection;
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
    private boolean deviceDetailsOpen = false;
    private boolean audioOpen = false;
    private boolean selectedGameAvailable;
    private boolean detectionNotificationPrompted;
    private SmartRecordingProfileSelector.AndroidAvcEncoderChecker codecChecker;
    private SmartRecordingProfileSelector.RecordingProfile resolvedProfile;
    private NetworkLatencyChecker latencyChecker;
    private boolean notificationPromptRequested = false;
    private boolean launchInProgress;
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
            deviceDetailsOpen = savedInstanceState.getBoolean(KEY_DEVICE_DETAILS_OPEN, false);
            audioOpen = savedInstanceState.getBoolean(KEY_AUDIO_OPEN, false);
            pendingRecording = GamePreset.deserialize(savedInstanceState.getString(KEY_PENDING_RECORDING));
            pendingLaunchPackage = savedInstanceState.getString(KEY_PENDING_GAME);
            notificationPromptRequested = savedInstanceState.getBoolean(KEY_NOTIFICATION_PROMPT);
        }

        applySystemBarInsetsTo(findViewById(R.id.layoutMainContent));
        bindViews();
        gameHub = GameHubStore.getInstance(this);
        showPopIcon = ScreenRecordingService.loadShowPopIconPref(this);
        codecChecker = new SmartRecordingProfileSelector.AndroidAvcEncoderChecker();
        latencyChecker = new NetworkLatencyChecker();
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
        outState.putBoolean(KEY_DEVICE_DETAILS_OPEN, deviceDetailsOpen);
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
        refreshGameSelection();
    }

    @Override
    protected void onPause() {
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
        if (latencyChecker != null) {
            latencyChecker.shutdown();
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
        tvReadyRam = findViewById(R.id.tvReadyRam);
        tvReadyThermal = findViewById(R.id.tvReadyThermal);
        tvReadyDisplay = findViewById(R.id.tvReadyDisplay);
        tvReadyNetwork = findViewById(R.id.tvReadyNetwork);
        tvReadyAdvisory = findViewById(R.id.tvReadyAdvisory);
        btnToggleDeviceDetails = findViewById(R.id.btnToggleDeviceDetails);
        layoutDeviceDetailsBody = findViewById(R.id.layoutDeviceDetailsBody);
        tvConnectionResult = findViewById(R.id.tvConnectionResult);
        btnCheckConnection = findViewById(R.id.btnCheckConnection);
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
        tvGamePresetSummary = findViewById(R.id.tvGamePresetSummary);
        layoutGameChips = findViewById(R.id.layoutGameChips);
    }

    private void wireListeners() {
        btnOpenGameBoost.setOnClickListener(v -> startActivity(new Intent(this, GameBoostActivity.class)
                .putExtra(GameBoostActivity.EXTRA_GAME_PACKAGE, selectedGame.packageName)));
        findViewById(R.id.btnGameDetection).setOnClickListener(v -> showGameDetectionDialog());
        findViewById(R.id.btnAddGames).setOnClickListener(v -> showGamePicker());
        findViewById(R.id.btnRefreshReadiness).setOnClickListener(v -> refreshReadinessAndProfile());
        findViewById(R.id.btnInternetSettings)
                .setOnClickListener(v -> DeviceReadinessDiagnostics.openInternetSettings(this));
        findViewById(R.id.btnDndSettings)
                .setOnClickListener(v -> DeviceReadinessDiagnostics.openDndSettings(this));

        btnCheckConnection.setOnClickListener(v -> runConnectionProbe());

        btnToggleDeviceDetails.setOnClickListener(v -> {
            deviceDetailsOpen = !deviceDetailsOpen;
            updateDeviceDetailsUi();
        });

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

        btnLaunchMlbb.setOnClickListener(v -> launchGameWithFeedback(selectedGame.packageName));
        btnRecordAndLaunch.setOnClickListener(v -> {
            if (ScreenRecordingService.isRecordingActive()) {
                stopRecordingService();
                return;
            }
            startRecordingRequest(selectedGameAvailable);
        });
    }

    private void showGameDetectionDialog() {
        Intent service = new Intent(this, GameDetectionService.class);
        if (GameDetectionService.isMonitoring()) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.game_detection_entry)
                    .setMessage(R.string.game_detection_running)
                    .setPositiveButton(R.string.game_detection_stop, (dialog, which) -> stopService(service))
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }
        GamePreset game = selectedGame;
        if (!gameHub.isPackageInstalled(game.packageName)) {
            showUnavailableGame(game.packageName);
            return;
        }
        boolean hasUsageAccess = GameDetectionService.hasUsageAccess(this);
        new AlertDialog.Builder(this)
                .setTitle(R.string.game_detection_entry)
                .setMessage(getString(R.string.game_detection_consent, game.displayName))
                .setPositiveButton(hasUsageAccess ? R.string.game_detection_start
                        : R.string.game_detection_usage_settings, (dialog, which) -> {
                    if (!hasUsageAccess) {
                        try {
                            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                            Toast.makeText(this, R.string.game_detection_usage_required, Toast.LENGTH_LONG).show();
                        } catch (RuntimeException e) {
                            Toast.makeText(this, R.string.game_detection_failed, Toast.LENGTH_SHORT).show();
                        }
                    } else if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED && !detectionNotificationPrompted) {
                        detectionNotificationPrompted = true;
                        requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS },
                                REQUEST_DETECTION_NOTIFICATIONS);
                    } else if (!GameDetectionService.canShowNotification(this)) {
                        Toast.makeText(this, R.string.game_detection_notification_required, Toast.LENGTH_LONG).show();
                    } else {
                        try {
                            startForegroundService(service.putExtra(GameDetectionService.EXTRA_PACKAGE, game.packageName));
                        } catch (RuntimeException e) {
                            Toast.makeText(this, R.string.game_detection_failed, Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void refreshGameSelection() {
        selectedGame = gameHub.getSelectedGame();
        selectedMode = selectedGame.recordingMode;
        selectedAudioMode = selectedGame.audioMode;
        preferLandscape = selectedGame.preferLandscape;
        tvSelectedGame.setText(selectedGame.displayName);
        int chipCount = layoutGameChips.getChildCount() - 1;
        if (chipCount > 0) {
            layoutGameChips.removeViews(1, chipCount);
        }
        for (GamePreset game : gameHub.getHubGames()) {
            Button chip = new Button(this);
            chip.setText(game.displayName);
            chip.setAllCaps(false);
            chip.setSingleLine();
            chip.setMaxWidth(Math.round(220 * getResources().getDisplayMetrics().density));
            chip.setEllipsize(TextUtils.TruncateAt.END);
            boolean selected = selectedGame.packageName.equals(game.packageName);
            chip.setSelected(selected);
            styleSelectableButton(chip, selected);
            chip.setOnClickListener(v -> {
                gameHub.setSelectedPackage(game.packageName);
                refreshGameSelection();
            });
            LinearLayout.LayoutParams chipLayout = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            chipLayout.setMarginStart(Math.round(4 * getResources().getDisplayMetrics().density));
            layoutGameChips.addView(chip, chipLayout);
        }
        updateGameBoostBanner(boostManager.refreshState());
        refreshReadinessAndProfile();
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
                getString(selectedGame.autoApplyOnLaunch ? R.string.hub_preset_on : R.string.hub_preset_off)));
    }

    private void refreshReadinessAndProfile() {
        DeviceReadinessDiagnostics.ReadinessReport report =
                DeviceReadinessDiagnostics.collect(this, preferLandscape);
        tvReadyRam.setText(report.ramSummary);
        tvReadyThermal.setText(report.thermalSummary);
        tvReadyDisplay.setText(getString(
                R.string.ready_display_power_format,
                report.displaySummary,
                report.batterySaverSummary));
        tvReadyNetwork.setText(report.networkSummary);

        if (codecChecker == null) {
            codecChecker = new SmartRecordingProfileSelector.AndroidAvcEncoderChecker();
        }
        resolvedProfile = SmartRecordingProfileSelector.selectProfile(
                selectedMode,
                report.snapshot,
                codecChecker);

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
                resolvedProfile.inspectedCodecName));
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
        refreshReadinessAndProfile();
    }

    private void selectOrientation(boolean landscape) {
        preferLandscape = landscape;
        persistPreferences();
        refreshReadinessAndProfile();
    }

    private void selectAudioMode(SmartRecordingProfileSelector.AudioMode audioMode) {
        selectedAudioMode = audioMode;
        persistPreferences();
        refreshReadinessAndProfile();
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
        updateDeviceDetailsUi();
        updateStudioDrawerUi();
        updateAudioDisclosureUi();
    }

    private void updateDeviceDetailsUi() {
        btnToggleDeviceDetails.setText(
                deviceDetailsOpen ? R.string.device_details_open : R.string.device_details_closed);
        layoutDeviceDetailsBody.setVisibility(deviceDetailsOpen ? View.VISIBLE : View.GONE);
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

    private void runConnectionProbe() {
        btnCheckConnection.setEnabled(false);
        tvConnectionResult.setText(R.string.connection_running);
        latencyChecker.runProbe(result -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            btnCheckConnection.setEnabled(true);
            tvConnectionResult.setText(result.formatDisplayText());
        });
    }

    private void startRecordingRequest(boolean launchGame) {
        if (pendingRecording == null && !launchInProgress) {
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
        if (requestCode == REQUEST_DETECTION_NOTIFICATIONS) {
            Toast.makeText(this, grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED
                    ? R.string.game_detection_retry : R.string.game_detection_notification_required,
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (pendingRecording == null) {
            return;
        }
        if (requestCode == REQUEST_POST_NOTIFICATIONS) {
            beginRecordingConsentFlow();
        } else if (requestCode == REQUEST_RECORD_AUDIO) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (!granted) {
                pendingRecording = pendingRecording.withRecordingSettings(
                        pendingRecording.recordingMode, pendingRecording.preferLandscape,
                        SmartRecordingProfileSelector.AudioMode.MUTE);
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

        DeviceReadinessDiagnostics.ReadinessReport report =
                DeviceReadinessDiagnostics.collect(this, preset.preferLandscape);
        if (codecChecker == null) {
            codecChecker = new SmartRecordingProfileSelector.AndroidAvcEncoderChecker();
        }
        SmartRecordingProfileSelector.RecordingProfile profile =
                SmartRecordingProfileSelector.selectProfile(preset.recordingMode, report.snapshot, codecChecker);

        Intent startIntent = new Intent(this, ScreenRecordingService.class);
        startIntent.setAction(ScreenRecordingService.ACTION_START);
        startIntent.putExtra(ScreenRecordingService.EXTRA_RESULT_CODE, resultCode);
        startIntent.putExtra(ScreenRecordingService.EXTRA_RESULT_DATA, data);
        startIntent.putExtra(ScreenRecordingService.EXTRA_WIDTH, profile.width);
        startIntent.putExtra(ScreenRecordingService.EXTRA_HEIGHT, profile.height);
        startIntent.putExtra(ScreenRecordingService.EXTRA_FPS, profile.fps);
        startIntent.putExtra(ScreenRecordingService.EXTRA_BITRATE, profile.bitrateBps);
        startIntent.putExtra(ScreenRecordingService.EXTRA_BASELINE, profile.preferBaselineProfile);
        startIntent.putExtra(ScreenRecordingService.EXTRA_AUDIO_MODE, preset.audioMode.name());
        startIntent.putExtra(ScreenRecordingService.EXTRA_CODEC_NAME, profile.inspectedCodecName);
        startIntent.putExtra(ScreenRecordingService.EXTRA_SHOW_POP_ICON, showPopIcon);
        try {
            startForegroundService(startIntent);
        } catch (RuntimeException ex) {
            tvRecordingStatus.setText(getString(R.string.recording_error, ex.getMessage()));
            return;
        }

        if (launchPackage != null) {
            codecChecker = null;
            resolvedProfile = null;
            launchGameWithFeedback(launchPackage);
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
        if (launchInProgress) {
            return;
        }
        if (!gameHub.isPackageInstalled(packageName)) {
            showUnavailableGame(packageName);
            return;
        }
        launchInProgress = true;
        syncRecordingButtons();
        boostManager.applyPreLaunchBoostIfEnabled(packageName, () -> {
            launchInProgress = false;
            if (isFinishing() || isDestroyed()) {
                return;
            }
            syncRecordingButtons();
            if (!gameHub.launchGame(this, packageName)) {
                showUnavailableGame(packageName);
            }
        });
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

        btnLaunchMlbb.setEnabled(selectedGameAvailable && !launchInProgress);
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
        if (active) {
            btnPauseResumeMain.setText(paused ? R.string.btn_resume_recording : R.string.btn_pause_recording);
            btnPauseResumeMain.setBackground(createFiestaActionDrawable(
                    paused ? R.color.fiesta_accent : R.color.fiesta_warning));
            tvRecordingStatus.setText(getString(
                    paused ? R.string.recording_paused : R.string.recording_active,
                    ScreenRecordingService.getActiveWidth(),
                    ScreenRecordingService.getActiveHeight(),
                    ScreenRecordingService.getActiveFps()));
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
    public void onRecordingPausedChanged(boolean paused) {
        syncRecordingButtons();
    }

    @Override
    public void onRecordingStopped(String savedDisplayName, boolean stoppedExternally) {
        syncRecordingButtons();
        if (stoppedExternally) {
            tvRecordingStatus.setText(R.string.recording_stopped_external);
        } else {
            tvRecordingStatus.setText(getString(R.string.recording_stopped_saved, savedDisplayName));
        }
    }

    @Override
    public void onRecordingFailed(String message) {
        syncRecordingButtons();
        tvRecordingStatus.setText(getString(R.string.recording_error, message));
    }
}
