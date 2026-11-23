package ph.taduwa.app;

import android.app.Activity;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

/**
 * Fiesta Grid screen for real, reversible, no-root MLBB Game & Network Boost via Shizuku.
 */
public class GameBoostActivity extends Activity implements ShizukuBoostManager.StateListener {

    private ShizukuBoostManager boostManager;
    private NetworkLatencyChecker latencyChecker;

    private TextView tvBoostStatusPill;
    private TextView tvShizukuDetail;
    private TextView tvBoostSetupSteps;
    private Button btnShizukuAction;
    private Button btnBoostOff;
    private Button btnBoostPerf;
    private Button btnBoostGpu85;
    private Button btnBoostGpu75;
    private TextView tvBoostProfileNote;
    private Button btnToggleQuietBg;
    private Button btnToggleAutoDnd;
    private Button btnToggleNetBoost;
    private Button btnDnsDefault;
    private Button btnDnsCloudflare;
    private Button btnDnsGoogle;
    private Button btnToggleAutoLaunch;
    private Button btnApplyBoost;
    private Button btnResetBoost;
    private Button btnCompileMlbb;
    private Button btnReadTelemetry;
    private Button btnRunNetTest;
    private TextView tvBoostLog;

    private GameBoostCommands.BoostProfile selectedProfile = GameBoostCommands.BoostProfile.OFF;
    private GameBoostCommands.DnsPreset selectedDns = GameBoostCommands.DnsPreset.DEFAULT;
    private boolean quietBg = true;
    private boolean autoDnd = true;
    private boolean networkBoost = true;
    private boolean autoApplyOnLaunch = true;
    private ShizukuBoostManager.ShizukuState latestState = ShizukuBoostManager.ShizukuState.NOT_INSTALLED;
    private boolean commandRunning = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_game_boost);

        MainActivity.applySystemBarInsetsTo(findViewById(R.id.layoutBoostContent));
        bindViews();

        boostManager = ShizukuBoostManager.getInstance(this);
        boostManager.ensureInitialized();
        latencyChecker = new NetworkLatencyChecker();

        selectedProfile = boostManager.getSavedProfile();
        selectedDns = boostManager.getSavedDnsPreset();
        quietBg = boostManager.isQuietBgEnabled();
        autoDnd = boostManager.isAutoDndEnabled();
        networkBoost = boostManager.isNetworkBoostEnabled();
        autoApplyOnLaunch = boostManager.isAutoApplyOnLaunchEnabled();

        wireListeners();
        updateProfileAndToggleUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        boostManager.addStateListener(this);
        onShizukuStateChanged(boostManager.refreshState());
    }

    @Override
    protected void onPause() {
        boostManager.removeStateListener(this);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (latencyChecker != null) {
            latencyChecker.shutdown();
        }
        super.onDestroy();
    }

    private void bindViews() {
        tvBoostStatusPill = findViewById(R.id.tvBoostStatusPill);
        tvShizukuDetail = findViewById(R.id.tvShizukuDetail);
        tvBoostSetupSteps = findViewById(R.id.tvBoostSetupSteps);
        btnShizukuAction = findViewById(R.id.btnShizukuAction);
        btnBoostOff = findViewById(R.id.btnBoostOff);
        btnBoostPerf = findViewById(R.id.btnBoostPerf);
        btnBoostGpu85 = findViewById(R.id.btnBoostGpu85);
        btnBoostGpu75 = findViewById(R.id.btnBoostGpu75);
        tvBoostProfileNote = findViewById(R.id.tvBoostProfileNote);
        btnToggleQuietBg = findViewById(R.id.btnToggleQuietBg);
        btnToggleAutoDnd = findViewById(R.id.btnToggleAutoDnd);
        btnToggleNetBoost = findViewById(R.id.btnToggleNetBoost);
        btnDnsDefault = findViewById(R.id.btnDnsDefault);
        btnDnsCloudflare = findViewById(R.id.btnDnsCloudflare);
        btnDnsGoogle = findViewById(R.id.btnDnsGoogle);
        btnToggleAutoLaunch = findViewById(R.id.btnToggleAutoLaunch);
        btnApplyBoost = findViewById(R.id.btnApplyBoost);
        btnResetBoost = findViewById(R.id.btnResetBoost);
        btnCompileMlbb = findViewById(R.id.btnCompileMlbb);
        btnReadTelemetry = findViewById(R.id.btnReadTelemetry);
        btnRunNetTest = findViewById(R.id.btnRunNetTest);
        tvBoostLog = findViewById(R.id.tvBoostLog);
    }

    private void wireListeners() {
        findViewById(R.id.btnBoostBack).setOnClickListener(v -> finish());

        btnShizukuAction.setOnClickListener(v -> handleShizukuPrimaryAction());

        btnBoostOff.setOnClickListener(v -> selectProfile(GameBoostCommands.BoostProfile.OFF));
        btnBoostPerf.setOnClickListener(v -> selectProfile(GameBoostCommands.BoostProfile.PERFORMANCE));
        btnBoostGpu85.setOnClickListener(v -> selectProfile(GameBoostCommands.BoostProfile.SMOOTH_GPU_85));
        btnBoostGpu75.setOnClickListener(v -> selectProfile(GameBoostCommands.BoostProfile.MAX_COOLING_75));

        btnToggleQuietBg.setOnClickListener(v -> {
            quietBg = !quietBg;
            savePrefsAndUpdateUi();
        });
        btnToggleAutoDnd.setOnClickListener(v -> {
            autoDnd = !autoDnd;
            savePrefsAndUpdateUi();
        });
        btnToggleNetBoost.setOnClickListener(v -> {
            networkBoost = !networkBoost;
            savePrefsAndUpdateUi();
        });

        btnDnsDefault.setOnClickListener(v -> selectDns(GameBoostCommands.DnsPreset.DEFAULT));
        btnDnsCloudflare.setOnClickListener(v -> selectDns(GameBoostCommands.DnsPreset.CLOUDFLARE));
        btnDnsGoogle.setOnClickListener(v -> selectDns(GameBoostCommands.DnsPreset.GOOGLE));

        btnToggleAutoLaunch.setOnClickListener(v -> {
            autoApplyOnLaunch = !autoApplyOnLaunch;
            savePrefsAndUpdateUi();
        });

        btnApplyBoost.setOnClickListener(v -> runCommand(
                () -> boostManager.applyMatchBoost(this::onCommandComplete)));
        btnResetBoost.setOnClickListener(v -> {
            selectedProfile = GameBoostCommands.BoostProfile.OFF;
            selectedDns = GameBoostCommands.DnsPreset.DEFAULT;
            updateProfileAndToggleUi();
            runCommand(() -> boostManager.resetAllTweaks(this::onCommandComplete));
        });
        btnCompileMlbb.setOnClickListener(v -> runCommand(
                () -> boostManager.compileMlbbForSpeed(this::onCommandComplete)));
        btnReadTelemetry.setOnClickListener(v -> runCommand(
                () -> boostManager.readLiveTelemetry(this::onCommandComplete)));
        btnRunNetTest.setOnClickListener(v -> runNetworkStabilityTest());
    }

    private void handleShizukuPrimaryAction() {
        switch (latestState) {
            case NOT_INSTALLED:
            case NOT_RUNNING:
                ShizukuBoostManager.openShizukuApp(this);
                break;
            case PERMISSION_NEEDED:
                boostManager.requestPermission();
                break;
            case CONNECTING:
                onShizukuStateChanged(boostManager.refreshState());
                break;
            case READY:
                runCommand(() -> boostManager.probeCapabilities(this::onCommandComplete));
                break;
        }
    }

    private void selectProfile(GameBoostCommands.BoostProfile profile) {
        selectedProfile = profile;
        savePrefsAndUpdateUi();
    }

    private void selectDns(GameBoostCommands.DnsPreset preset) {
        selectedDns = preset;
        savePrefsAndUpdateUi();
    }

    private void savePrefsAndUpdateUi() {
        boostManager.savePreferences(
                selectedProfile, quietBg, autoDnd, networkBoost, selectedDns, autoApplyOnLaunch);
        updateProfileAndToggleUi();
    }

    private void updateProfileAndToggleUi() {
        MainActivity.styleSelectableButton(
                btnBoostOff, selectedProfile == GameBoostCommands.BoostProfile.OFF);
        MainActivity.styleSelectableButton(
                btnBoostPerf, selectedProfile == GameBoostCommands.BoostProfile.PERFORMANCE);
        MainActivity.styleSelectableButton(
                btnBoostGpu85, selectedProfile == GameBoostCommands.BoostProfile.SMOOTH_GPU_85);
        MainActivity.styleSelectableButton(
                btnBoostGpu75, selectedProfile == GameBoostCommands.BoostProfile.MAX_COOLING_75);

        switch (selectedProfile) {
            case PERFORMANCE:
                tvBoostProfileNote.setText(R.string.boost_note_perf);
                break;
            case SMOOTH_GPU_85:
                tvBoostProfileNote.setText(R.string.boost_note_gpu85);
                break;
            case MAX_COOLING_75:
                tvBoostProfileNote.setText(R.string.boost_note_gpu75);
                break;
            case OFF:
            default:
                tvBoostProfileNote.setText(R.string.boost_note_off);
                break;
        }

        btnToggleQuietBg.setText(
                quietBg ? R.string.boost_toggle_quiet_bg_on : R.string.boost_toggle_quiet_bg_off);
        MainActivity.styleSelectableButton(btnToggleQuietBg, quietBg);

        btnToggleAutoDnd.setText(
                autoDnd ? R.string.boost_toggle_auto_dnd_on : R.string.boost_toggle_auto_dnd_off);
        MainActivity.styleSelectableButton(btnToggleAutoDnd, autoDnd);

        btnToggleNetBoost.setText(
                networkBoost ? R.string.boost_toggle_net_on : R.string.boost_toggle_net_off);
        MainActivity.styleSelectableButton(btnToggleNetBoost, networkBoost);

        MainActivity.styleSelectableButton(
                btnDnsDefault, selectedDns == GameBoostCommands.DnsPreset.DEFAULT);
        MainActivity.styleSelectableButton(
                btnDnsCloudflare, selectedDns == GameBoostCommands.DnsPreset.CLOUDFLARE);
        MainActivity.styleSelectableButton(
                btnDnsGoogle, selectedDns == GameBoostCommands.DnsPreset.GOOGLE);

        btnToggleAutoLaunch.setText(
                autoApplyOnLaunch ? R.string.boost_toggle_auto_launch_on : R.string.boost_toggle_auto_launch_off);
        MainActivity.styleSelectableButton(btnToggleAutoLaunch, autoApplyOnLaunch);
    }

    private void runNetworkStabilityTest() {
        if (commandRunning) {
            return;
        }
        commandRunning = true;
        tvBoostLog.setText(R.string.boost_net_test_running);
        syncActionAvailability();

        if (latestState == ShizukuBoostManager.ShizukuState.READY) {
            boostManager.readNetworkDiagnostics((ignoredOk, radioSummary) ->
                    latencyChecker.runStabilityTest(result ->
                            onCommandComplete(true, radioSummary + "\n\n" + result.formatDisplayText())));
        } else {
            latencyChecker.runStabilityTest(result ->
                    onCommandComplete(true,
                            "Shizuku radio inspection not connected.\n\n" + result.formatDisplayText()));
        }
    }

    @Override
    public void onShizukuStateChanged(ShizukuBoostManager.ShizukuState state) {
        latestState = state;
        int pillTextRes;
        int pillFillRes;
        boolean showSetupSteps = true;

        switch (state) {
            case NOT_RUNNING:
                pillTextRes = R.string.boost_pill_off;
                pillFillRes = R.color.fiesta_warning;
                tvShizukuDetail.setText(R.string.boost_status_not_running);
                btnShizukuAction.setText(R.string.boost_btn_open_shizuku);
                btnShizukuAction.setBackgroundResource(R.drawable.bg_button_primary);
                break;
            case PERMISSION_NEEDED:
                pillTextRes = R.string.boost_pill_perm;
                pillFillRes = R.color.fiesta_warning;
                tvShizukuDetail.setText(R.string.boost_status_permission);
                btnShizukuAction.setText(R.string.boost_btn_grant);
                btnShizukuAction.setBackgroundResource(R.drawable.bg_button_primary);
                break;
            case CONNECTING:
                pillTextRes = R.string.boost_pill_connecting;
                pillFillRes = R.color.fiesta_warning;
                tvShizukuDetail.setText(R.string.boost_status_connecting);
                btnShizukuAction.setText(R.string.boost_btn_probe);
                btnShizukuAction.setBackgroundResource(R.drawable.bg_button_secondary);
                break;
            case READY:
                pillTextRes = R.string.boost_pill_ready;
                pillFillRes = R.color.fiesta_accent;
                tvShizukuDetail.setText(R.string.boost_status_ready);
                btnShizukuAction.setText(R.string.boost_btn_probe);
                btnShizukuAction.setBackgroundResource(R.drawable.bg_button_secondary);
                showSetupSteps = false;
                break;
            case NOT_INSTALLED:
            default:
                pillTextRes = R.string.boost_pill_setup;
                pillFillRes = R.color.fiesta_soft;
                tvShizukuDetail.setText(R.string.boost_status_not_installed);
                btnShizukuAction.setText(R.string.boost_btn_open_shizuku);
                btnShizukuAction.setBackgroundResource(R.drawable.bg_button_primary);
                break;
        }

        tvBoostStatusPill.setText(pillTextRes);
        Drawable bg = tvBoostStatusPill.getBackground();
        if (bg instanceof GradientDrawable) {
            ((GradientDrawable) bg.mutate()).setColor(getColor(pillFillRes));
        }
        tvBoostSetupSteps.setVisibility(showSetupSteps ? View.VISIBLE : View.GONE);
        syncActionAvailability();
    }

    private void runCommand(Runnable action) {
        if (commandRunning) {
            return;
        }
        commandRunning = true;
        tvBoostLog.setText(R.string.boost_log_running);
        syncActionAvailability();
        action.run();
    }

    private void onCommandComplete(boolean ignoredOk, String summary) {
        commandRunning = false;
        tvBoostLog.setText(summary);
        syncActionAvailability();
    }

    private void syncActionAvailability() {
        boolean ready = latestState == ShizukuBoostManager.ShizukuState.READY && !commandRunning;
        btnApplyBoost.setEnabled(ready);
        btnApplyBoost.setAlpha(ready ? 1.0f : 0.55f);
        btnResetBoost.setEnabled(ready);
        btnResetBoost.setAlpha(ready ? 1.0f : 0.55f);
        btnCompileMlbb.setEnabled(ready);
        btnCompileMlbb.setAlpha(ready ? 1.0f : 0.55f);
        btnReadTelemetry.setEnabled(ready);
        btnReadTelemetry.setAlpha(ready ? 1.0f : 0.55f);
        btnRunNetTest.setEnabled(!commandRunning);
        btnShizukuAction.setEnabled(!commandRunning);
    }

    static int profileShortLabelRes(GameBoostCommands.BoostProfile profile) {
        if (profile == null) {
            return R.string.boost_profile_off;
        }
        switch (profile) {
            case PERFORMANCE:
                return R.string.boost_profile_perf;
            case SMOOTH_GPU_85:
                return R.string.boost_profile_gpu85;
            case MAX_COOLING_75:
                return R.string.boost_profile_gpu75;
            case OFF:
            default:
                return R.string.boost_profile_off;
        }
    }
}
