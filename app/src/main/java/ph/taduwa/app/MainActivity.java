package ph.taduwa.app;

import android.Manifest;
import android.app.Activity;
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
import android.widget.LinearLayout;
import android.widget.TextView;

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
    private static final String KEY_DEVICE_DETAILS_OPEN = "taduwa_device_details_open";
    private static final String KEY_AUDIO_OPEN = "taduwa_audio_open";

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

    private SmartRecordingProfileSelector.Mode selectedMode = SmartRecordingProfileSelector.Mode.BALANCED_30;
    private SmartRecordingProfileSelector.AudioMode selectedAudioMode =
            SmartRecordingProfileSelector.AudioMode.GAME_AUDIO;
    private boolean preferLandscape = true;
    private boolean showPopIcon = true;
    private boolean studioOpen = false;
    private boolean deviceDetailsOpen = false;
    private boolean audioOpen = false;
    private boolean mlbbInstalledCached = false;
    private SmartRecordingProfileSelector.AndroidAvcEncoderChecker codecChecker;
    private SmartRecordingProfileSelector.RecordingProfile resolvedProfile;
    private NetworkLatencyChecker latencyChecker;
    private boolean launchMlbbAfterConsent = false;
    private boolean notificationPromptRequested = false;
    private ShizukuBoostManager boostManager;
    private final ShizukuBoostManager.StateListener shizukuStateListener = this::updateGameBoostBanner;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        if (savedInstanceState != null) {
            studioOpen = savedInstanceState.getBoolean(KEY_STUDIO_OPEN, false);
            deviceDetailsOpen = savedInstanceState.getBoolean(KEY_DEVICE_DETAILS_OPEN, false);
            audioOpen = savedInstanceState.getBoolean(KEY_AUDIO_OPEN, false);
        }

        applySystemBarInsetsTo(findViewById(R.id.layoutMainContent));
        bindViews();
        selectedMode = ScreenRecordingService.loadModePref(this);
        preferLandscape = ScreenRecordingService.loadPreferLandscapePref(this);
        selectedAudioMode = ScreenRecordingService.loadAudioModePref(this);
        showPopIcon = ScreenRecordingService.loadShowPopIconPref(this);
        codecChecker = new SmartRecordingProfileSelector.AndroidAvcEncoderChecker();
        latencyChecker = new NetworkLatencyChecker();
        boostManager = ShizukuBoostManager.getInstance(this);
        boostManager.ensureInitialized();

        wireListeners();
        ScreenRecordingService.setListener(this);
        refreshReadinessAndProfile();
        syncRecordingButtons();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(KEY_STUDIO_OPEN, studioOpen);
        outState.putBoolean(KEY_DEVICE_DETAILS_OPEN, deviceDetailsOpen);
        outState.putBoolean(KEY_AUDIO_OPEN, audioOpen);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ScreenRecordingService.setListener(this);
        boostManager.addStateListener(shizukuStateListener);
        updateGameBoostBanner(boostManager.refreshState());
        refreshReadinessAndProfile();
        syncRecordingButtons();
    }

    @Override
    protected void onPause() {
        if (boostManager != null) {
            boostManager.removeStateListener(shizukuStateListener);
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
    }

    private void wireListeners() {
        btnOpenGameBoost.setOnClickListener(
                v -> startActivity(new Intent(this, GameBoostActivity.class)));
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
                launchMlbbAfterConsent = false;
                beginRecordingConsentFlow();
            }
        });

        btnPauseResumeMain.setOnClickListener(v -> sendServiceAction(ScreenRecordingService.ACTION_TOGGLE_PAUSE));
        btnScreenshotMain.setOnClickListener(v -> sendServiceAction(ScreenRecordingService.ACTION_SCREENSHOT));

        btnLaunchMlbb.setOnClickListener(v -> launchMlbbWithFeedback());
        btnRecordAndLaunch.setOnClickListener(v -> {
            if (ScreenRecordingService.isRecordingActive()) {
                stopRecordingService();
                return;
            }
            launchMlbbAfterConsent = mlbbInstalledCached;
            beginRecordingConsentFlow();
        });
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

        mlbbInstalledCached = report.mlbbInstalled;
        if (mlbbInstalledCached) {
            tvMlbbStatus.setVisibility(View.GONE);
        } else {
            tvMlbbStatus.setText(R.string.mlbb_not_installed);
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
            persistPreferences();
            Intent intent = new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
            return;
        }
        showPopIcon = !showPopIcon;
        persistPreferences();
        if (!showPopIcon && FloatingOverlayService.isOverlayVisible()) {
            FloatingOverlayService.sendOverlayCommand(this, FloatingOverlayService.ACTION_DISMISS);
        }
        updateControlButtons();
    }

    private void persistPreferences() {
        ScreenRecordingService.savePreferences(
                this, selectedMode, preferLandscape, selectedAudioMode, showPopIcon);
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
                        GameBoostActivity.profileShortLabelRes(boostManager.getSavedProfile()));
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
            btnCheckConnection.setEnabled(true);
            tvConnectionResult.setText(result.formatDisplayText());
        });
    }

    private void beginRecordingConsentFlow() {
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
        if (selectedAudioMode != SmartRecordingProfileSelector.AudioMode.MUTE
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                    new String[] { Manifest.permission.RECORD_AUDIO },
                    REQUEST_RECORD_AUDIO);
            return;
        }
        requestFreshScreenCaptureConsent();
    }

    private void requestFreshScreenCaptureConsent() {
        refreshReadinessAndProfile();
        MediaProjectionManager projectionManager =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (projectionManager == null) {
            tvRecordingStatus.setText(getString(R.string.recording_error, "MediaProjection unavailable"));
            launchMlbbAfterConsent = false;
            return;
        }
        @SuppressWarnings("deprecation")
        Intent captureIntent = projectionManager.createScreenCaptureIntent();
        startActivityForResult(captureIntent, REQUEST_MEDIA_PROJECTION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_POST_NOTIFICATIONS) {
            beginRecordingConsentFlow();
            return;
        }
        if (requestCode == REQUEST_RECORD_AUDIO) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (!granted) {
                selectedAudioMode = SmartRecordingProfileSelector.AudioMode.MUTE;
                refreshReadinessAndProfile();
                tvRecordingStatus.setText(R.string.recording_audio_denied_fallback);
                launchMlbbAfterConsent = false;
                return;
            }
            requestFreshScreenCaptureConsent();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_MEDIA_PROJECTION) {
            return;
        }
        if (resultCode != RESULT_OK || data == null) {
            launchMlbbAfterConsent = false;
            tvRecordingStatus.setText(R.string.recording_permission_denied);
            return;
        }

        if (resolvedProfile == null) {
            refreshReadinessAndProfile();
        }

        Intent startIntent = new Intent(this, ScreenRecordingService.class);
        startIntent.setAction(ScreenRecordingService.ACTION_START);
        startIntent.putExtra(ScreenRecordingService.EXTRA_RESULT_CODE, resultCode);
        startIntent.putExtra(ScreenRecordingService.EXTRA_RESULT_DATA, data);
        startIntent.putExtra(ScreenRecordingService.EXTRA_WIDTH, resolvedProfile.width);
        startIntent.putExtra(ScreenRecordingService.EXTRA_HEIGHT, resolvedProfile.height);
        startIntent.putExtra(ScreenRecordingService.EXTRA_FPS, resolvedProfile.fps);
        startIntent.putExtra(ScreenRecordingService.EXTRA_BITRATE, resolvedProfile.bitrateBps);
        startIntent.putExtra(ScreenRecordingService.EXTRA_BASELINE, resolvedProfile.preferBaselineProfile);
        startIntent.putExtra(ScreenRecordingService.EXTRA_AUDIO_MODE, selectedAudioMode.name());
        startIntent.putExtra(ScreenRecordingService.EXTRA_CODEC_NAME, resolvedProfile.inspectedCodecName);
        startIntent.putExtra(ScreenRecordingService.EXTRA_SHOW_POP_ICON, showPopIcon);
        startForegroundService(startIntent);

        if (launchMlbbAfterConsent) {
            launchMlbbAfterConsent = false;
            codecChecker = null;
            resolvedProfile = null;
            launchMlbbWithFeedback();
        }
    }

    private void stopRecordingService() {
        sendServiceAction(ScreenRecordingService.ACTION_STOP);
    }

    private void sendServiceAction(String action) {
        Intent intent = new Intent(this, ScreenRecordingService.class);
        intent.setAction(action);
        startService(intent);
    }

    private void launchMlbbWithFeedback() {
        if (boostManager != null) {
            boostManager.applyPreLaunchBoostIfEnabled();
        }
        if (!DeviceReadinessDiagnostics.launchMlbb(this)) {
            tvMlbbStatus.setText(R.string.mlbb_not_installed);
            tvMlbbStatus.setVisibility(View.VISIBLE);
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
            btnRecordAndLaunch.setText(mlbbInstalledCached
                    ? R.string.btn_record_and_launch
                    : R.string.btn_record_only_missing);
        }

        btnLaunchMlbb.setEnabled(mlbbInstalledCached);
        if (!mlbbInstalledCached) {
            btnLaunchMlbb.setText(R.string.btn_play_only_unavailable);
        } else {
            btnLaunchMlbb.setText(active ? R.string.btn_return_mlbb : R.string.btn_launch_mlbb);
        }
        btnLaunchMlbb.setTextColor(getColor(mlbbInstalledCached ? R.color.fiesta_ink : R.color.fiesta_muted));
        btnLaunchMlbb.setAlpha(mlbbInstalledCached ? 1.0f : 0.6f);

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
