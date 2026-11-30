package ph.taduwa.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Fiesta Grid screen for per-game Boost presets and active session controls.
 */
public class GameBoostActivity extends Activity
        implements ShizukuBoostManager.StateListener, ShizukuBoostManager.SessionListener {

    public static final String EXTRA_GAME_PACKAGE = "ph.taduwa.app.extra.GAME_PACKAGE";

    private ShizukuBoostManager boostManager;
    private NetworkLatencyChecker latencyChecker;
    private GameHubStore gameHub;
    private GamePreset targetGame;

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
    private Button btnKeepAliveApps;
    private Button btnToggleAutoDnd;
    private Button btnToggleNetBoost;
    private Button btnDnsDefault;
    private Button btnDnsCloudflare;
    private Button btnDnsGoogle;
    private Button btnToggleAutoLaunch;
    private Button btnToggleAutoRestore;
    private Button btnApplyBoost;
    private Button btnResetBoost;
    private Button btnCompileMlbb;
    private Button btnReadTelemetry;
    private Button btnRunNetTest;
    private TextView tvBoostLog;
    private TextView tvLastBoostLaunch;
    private String commandTargetPackage;
    private TextView tvBoostTargetGame;
    private Button btnSwitchBoostGame;
    private Button btnVerifyBoost;

    private GameBoostCommands.BoostProfile selectedProfile = GameBoostCommands.BoostProfile.OFF;
    private GameBoostCommands.DnsPreset selectedDns = GameBoostCommands.DnsPreset.DEFAULT;
    private boolean quietBg = true;
    private boolean autoDnd = true;
    private boolean networkBoost = true;
    private boolean autoApplyOnLaunch = true;
    private boolean autoRestore = true;
    private Set<String> keepAlivePackages = new HashSet<>();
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
        gameHub = GameHubStore.getInstance(this);

        autoRestore = boostManager.isAutoRestoreEnabled();
        keepAlivePackages = boostManager.getKeepAlivePackages();

        wireListeners();
        String target = savedInstanceState != null
                ? savedInstanceState.getString(EXTRA_GAME_PACKAGE)
                : getIntent().getStringExtra(EXTRA_GAME_PACKAGE);
        selectTargetGame(target);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(EXTRA_GAME_PACKAGE, targetGame.packageName);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        selectTargetGame(intent.getStringExtra(EXTRA_GAME_PACKAGE));
    }

    @Override
    protected void onResume() {
        super.onResume();
        boostManager.addStateListener(this);
        boostManager.addSessionListener(this);
        boostManager.evaluateAutoRestoreNow();
        onShizukuStateChanged(boostManager.refreshState());
        updateLastBoostLaunch();
    }

    @Override
    protected void onPause() {
        boostManager.removeStateListener(this);
        boostManager.removeSessionListener(this);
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
        btnKeepAliveApps = findViewById(R.id.btnKeepAliveApps);
        btnToggleAutoDnd = findViewById(R.id.btnToggleAutoDnd);
        btnToggleNetBoost = findViewById(R.id.btnToggleNetBoost);
        btnDnsDefault = findViewById(R.id.btnDnsDefault);
        btnDnsCloudflare = findViewById(R.id.btnDnsCloudflare);
        btnDnsGoogle = findViewById(R.id.btnDnsGoogle);
        btnToggleAutoLaunch = findViewById(R.id.btnToggleAutoLaunch);
        btnToggleAutoRestore = findViewById(R.id.btnToggleAutoRestore);
        btnApplyBoost = findViewById(R.id.btnApplyBoost);
        btnResetBoost = findViewById(R.id.btnResetBoost);
        btnCompileMlbb = findViewById(R.id.btnCompileMlbb);
        btnReadTelemetry = findViewById(R.id.btnReadTelemetry);
        btnRunNetTest = findViewById(R.id.btnRunNetTest);
        tvBoostLog = findViewById(R.id.tvBoostLog);
        tvLastBoostLaunch = findViewById(R.id.tvLastBoostLaunch);
        tvBoostTargetGame = findViewById(R.id.tvBoostTargetGame);
        btnSwitchBoostGame = findViewById(R.id.btnSwitchBoostGame);
        btnVerifyBoost = findViewById(R.id.btnVerifyBoost);
    }

    private void wireListeners() {
        findViewById(R.id.btnBoostBack).setOnClickListener(v -> finish());
        btnSwitchBoostGame.setOnClickListener(v -> showTargetPicker());

        btnShizukuAction.setOnClickListener(v -> handleShizukuPrimaryAction());

        btnBoostOff.setOnClickListener(v -> runCommand(() ->
                boostManager.turnOffBoostForGame(targetGame.packageName, this::onCommandComplete)));
        btnBoostPerf.setOnClickListener(v -> selectProfile(GameBoostCommands.BoostProfile.PERFORMANCE));
        btnBoostGpu85.setOnClickListener(v -> selectProfile(GameBoostCommands.BoostProfile.SMOOTH_GPU_85));
        btnBoostGpu75.setOnClickListener(v -> selectProfile(GameBoostCommands.BoostProfile.MAX_COOLING_75));

        btnToggleQuietBg.setOnClickListener(v -> {
            quietBg = !quietBg;
            savePrefsAndUpdateUi();
        });
        btnKeepAliveApps.setOnClickListener(v -> showKeepAlivePickerDialog());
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
        btnToggleAutoRestore.setOnClickListener(v -> {
            autoRestore = !autoRestore;
            boostManager.setAutoRestoreEnabled(autoRestore);
            updateProfileAndToggleUi();
        });

        btnApplyBoost.setOnClickListener(v -> runCommand(
                () -> boostManager.applyMatchBoost(targetGame.packageName, this::onCommandComplete)));
        btnResetBoost.setOnClickListener(v -> runCommand(
                () -> boostManager.restoreSessionTweaks(this::onCommandComplete)));
        btnVerifyBoost.setOnClickListener(v -> runCommand(
                () -> boostManager.verifyCurrentBoost(targetGame.packageName, this::onCommandComplete)));
        btnCompileMlbb.setOnClickListener(v -> runCommand(
                () -> boostManager.compileGameForSpeed(targetGame.packageName, this::onCommandComplete)));
        btnReadTelemetry.setOnClickListener(v -> runCommand(
                () -> boostManager.readLiveTelemetry(targetGame.packageName, this::onCommandComplete)));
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
                runCommand(() -> boostManager.probeCapabilities(targetGame.packageName, this::onCommandComplete));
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
        targetGame = gameHub.getPreset(targetGame.packageName).withBoostSettings(
                selectedProfile, quietBg, autoDnd, networkBoost, selectedDns, autoApplyOnLaunch);
        gameHub.savePreset(targetGame);
        updateProfileAndToggleUi();
    }

    private void selectTargetGame(String targetPackage) {
        targetGame = gameHub.getPreset(targetPackage);
        tvBoostLog.setText(R.string.boost_log_idle);
        updateLastBoostLaunch();
        selectedProfile = targetGame.boostProfile;
        selectedDns = targetGame.dnsPreset;
        quietBg = targetGame.quietBg;
        autoDnd = targetGame.autoDnd;
        networkBoost = targetGame.networkBoost;
        autoApplyOnLaunch = targetGame.autoApplyOnLaunch;
        tvBoostTargetGame.setText(getString(R.string.boost_target_game, targetGame.displayName));
        updateProfileAndToggleUi();
        syncActionAvailability();
    }

    private void showTargetPicker() {
        List<GamePreset> games = gameHub.getHubGames();
        String[] names = new String[games.size()];
        int selected = -1;
        for (int i = 0; i < games.size(); i++) {
            GamePreset game = games.get(i);
            names[i] = game.displayName;
            if (game.packageName.equals(targetGame.packageName)) {
                selected = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.boost_switch_game)
                .setSingleChoiceItems(names, selected, (dialog, index) -> {
                    selectTargetGame(games.get(index).packageName);
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showKeepAlivePickerDialog() {
        List<GameBoostCommands.KeepAliveApp> candidates = GameBoostCommands.KEEP_ALIVE_CANDIDATES;
        String[] labels = new String[candidates.size()];
        boolean[] checked = new boolean[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            GameBoostCommands.KeepAliveApp item = candidates.get(i);
            labels[i] = item.label;
            checked[i] = keepAlivePackages.contains(item.packageName);
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.boost_keep_alive_dialog_title)
                .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    Set<String> updated = new HashSet<>();
                    for (int i = 0; i < candidates.size(); i++) {
                        if (checked[i]) {
                            updated.add(candidates.get(i).packageName);
                        }
                    }
                    keepAlivePackages = updated;
                    boostManager.setKeepAlivePackages(updated);
                    updateProfileAndToggleUi();
                })
                .setNeutralButton(R.string.boost_keep_alive_clear, (dialog, which) -> {
                    keepAlivePackages = new HashSet<>();
                    boostManager.setKeepAlivePackages(keepAlivePackages);
                    updateProfileAndToggleUi();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void updateKeepAliveButtonText() {
        if (keepAlivePackages == null || keepAlivePackages.isEmpty()) {
            btnKeepAliveApps.setText(R.string.boost_keep_alive_none);
            MainActivity.styleSelectableButton(btnKeepAliveApps, false);
            return;
        }
        List<String> selectedLabels = new ArrayList<>();
        for (GameBoostCommands.KeepAliveApp app : GameBoostCommands.KEEP_ALIVE_CANDIDATES) {
            if (keepAlivePackages.contains(app.packageName)) {
                selectedLabels.add(app.label);
            }
        }
        if (selectedLabels.isEmpty()) {
            btnKeepAliveApps.setText(R.string.boost_keep_alive_none);
            MainActivity.styleSelectableButton(btnKeepAliveApps, false);
            return;
        }
        if (selectedLabels.size() <= 2) {
            btnKeepAliveApps.setText(getString(
                    R.string.boost_keep_alive_summary_names,
                    TextUtils.join(", ", selectedLabels)));
        } else {
            btnKeepAliveApps.setText(getString(
                    R.string.boost_keep_alive_summary_count,
                    selectedLabels.size(),
                    selectedLabels.get(0),
                    selectedLabels.get(1),
                    selectedLabels.size() - 2));
        }
        MainActivity.styleSelectableButton(btnKeepAliveApps, true);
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
        updateKeepAliveButtonText();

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

        btnToggleAutoRestore.setText(
                autoRestore ? R.string.boost_toggle_auto_restore_on : R.string.boost_toggle_auto_restore_off);
        MainActivity.styleSelectableButton(btnToggleAutoRestore, autoRestore);
    }

    private void runNetworkStabilityTest() {
        if (commandRunning) {
            return;
        }
        commandRunning = true;
        commandTargetPackage = targetGame.packageName;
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
    public void onBoostSessionChanged(boolean boostActive, boolean autoRestoreEnabled) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        autoRestore = autoRestoreEnabled;
        selectedProfile = gameHub.getPreset(targetGame.packageName).boostProfile;
        updateProfileAndToggleUi();
        onShizukuStateChanged(latestState);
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
                boolean active = boostManager != null && boostManager.isBoostActive();
                pillTextRes = active ? R.string.boost_pill_active : R.string.boost_pill_ready;
                pillFillRes = R.color.fiesta_accent;
                tvShizukuDetail.setText(active
                        ? getString(boostManager.isAutoRestoreEnabled()
                                ? R.string.boost_status_active_auto : R.string.boost_status_active_manual,
                                boostManager.getBoostedLabel())
                        : getString(R.string.boost_status_ready));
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

        if (boostManager.isRestorePending()) {
            pillTextRes = R.string.boost_pill_restore_pending;
            pillFillRes = R.color.fiesta_warning;
            tvShizukuDetail.setText(R.string.boost_restore_pending);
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
        commandTargetPackage = targetGame.packageName;
        tvBoostLog.setText(R.string.boost_log_running);
        syncActionAvailability();
        action.run();
    }

    private void updateLastBoostLaunch() {
        String report = boostManager.getLastLaunchReport(targetGame.packageName);
        tvLastBoostLaunch.setVisibility(report == null ? View.GONE : View.VISIBLE);
        tvLastBoostLaunch.setText(report);
    }

    private void onCommandComplete(boolean ignoredOk, String summary) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        commandRunning = false;
        if (targetGame.packageName.equals(commandTargetPackage)) tvBoostLog.setText(summary);
        syncActionAvailability();
    }

    private void syncActionAvailability() {
        boolean ready = latestState == ShizukuBoostManager.ShizukuState.READY && !commandRunning;
        boolean targetReady = ready && gameHub.isPackageInstalled(targetGame.packageName);
        boolean active = boostManager.isBoostActive();
        setActionEnabled(btnApplyBoost, targetReady && !boostManager.isRestorePending());
        setActionEnabled(btnResetBoost, active && !commandRunning);
        setActionEnabled(btnBoostOff, !commandRunning);
        setActionEnabled(btnBoostPerf, !commandRunning);
        setActionEnabled(btnBoostGpu85, !commandRunning);
        setActionEnabled(btnBoostGpu75, !commandRunning);
        setActionEnabled(btnVerifyBoost, ready && active && targetGame.packageName.equals(boostManager.getBoostedPackage())
                && !boostManager.isRestorePending());
        setActionEnabled(btnCompileMlbb, targetReady);
        setActionEnabled(btnReadTelemetry, targetReady);
        setActionEnabled(btnSwitchBoostGame, !commandRunning && gameHub.getHubGames().size() > 1);
        btnRunNetTest.setEnabled(!commandRunning);
        btnShizukuAction.setEnabled(!commandRunning);
    }

    private static void setActionEnabled(Button button, boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1.0f : 0.55f);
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
