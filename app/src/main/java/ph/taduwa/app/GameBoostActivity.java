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
    private Button btnToggleAutoLaunch;
    private Button btnToggleAutoRestore;
    private Button btnApplyBoost;
    private Button btnResetBoost;
    private Button btnCompileMlbb;
    private TextView tvBoostLog;
    private TextView tvLastBoostLaunch;
    private String commandTargetPackage;
    private TextView tvBoostTargetGame;
    private Button btnSwitchBoostGame;
    private Button btnVerifyBoost;

    private GameBoostCommands.BoostProfile selectedProfile = GameBoostCommands.BoostProfile.OFF;
    private boolean quietBg;
    private boolean autoDnd = true;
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
        btnToggleAutoLaunch = findViewById(R.id.btnToggleAutoLaunch);
        btnToggleAutoRestore = findViewById(R.id.btnToggleAutoRestore);
        btnApplyBoost = findViewById(R.id.btnApplyBoost);
        btnResetBoost = findViewById(R.id.btnResetBoost);
        btnCompileMlbb = findViewById(R.id.btnCompileMlbb);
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

        findViewById(R.id.btnCloseApps).setOnClickListener(v -> showClosePicker());
        btnToggleQuietBg.setOnClickListener(v -> {
            if (targetGame.closePackages.isEmpty()) {
                showClosePicker();
                return;
            }
            quietBg = !quietBg;
            savePrefsAndUpdateUi();
        });
        btnKeepAliveApps.setOnClickListener(v -> showKeepAlivePickerDialog());
        btnToggleAutoDnd.setOnClickListener(v -> {
            autoDnd = !autoDnd;
            savePrefsAndUpdateUi();
        });
        btnToggleAutoLaunch.setOnClickListener(v -> {
            autoApplyOnLaunch = !autoApplyOnLaunch;
            if (autoApplyOnLaunch) offerNotifications();
            savePrefsAndUpdateUi();
        });
        btnToggleAutoRestore.setOnClickListener(v -> {
            autoRestore = !autoRestore;
            boostManager.setAutoRestoreEnabled(autoRestore);
            updateProfileAndToggleUi();
        });

        btnApplyBoost.setOnClickListener(v -> {
            offerNotifications();
            runCommand(() -> boostManager.applyMatchBoost(targetGame.packageName, this::onCommandComplete));
        });
        btnResetBoost.setOnClickListener(v -> runCommand(
                () -> boostManager.restoreSessionTweaks(this::onCommandComplete)));
        btnVerifyBoost.setOnClickListener(v -> runCommand(
                () -> boostManager.verifyCurrentBoost(targetGame.packageName, this::onCommandComplete)));
        btnCompileMlbb.setOnClickListener(v -> runCommand(
                () -> boostManager.compileGameForSpeed(targetGame.packageName, this::onCommandComplete)));
    }

    private void offerNotifications() {
        if (android.os.Build.VERSION.SDK_INT < 33
                || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED
                || getPreferences(MODE_PRIVATE).getBoolean("restore_prompt", false)) return;
        getPreferences(MODE_PRIVATE).edit().putBoolean("restore_prompt", true).apply();
        new AlertDialog.Builder(this).setMessage(R.string.boost_notification_offer)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> requestPermissions(
                        new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 2003))
                .setNegativeButton(android.R.string.cancel, null).show();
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

    private void savePrefsAndUpdateUi() {
        targetGame = gameHub.getPreset(targetGame.packageName).withBoostSettings(
                selectedProfile, quietBg, autoDnd, autoApplyOnLaunch);
        gameHub.savePreset(targetGame);
        quietBg = targetGame.quietBg;
        updateProfileAndToggleUi();
    }

    private void selectTargetGame(String targetPackage) {
        targetGame = gameHub.getPreset(targetPackage);
        tvBoostLog.setText(R.string.boost_log_idle);
        updateLastBoostLaunch();
        selectedProfile = targetGame.boostProfile;
        quietBg = targetGame.quietBg;
        autoDnd = targetGame.autoDnd;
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

    private void showClosePicker() {
        List<GameBoostCommands.KeepAliveApp> candidates = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        GamePreset game = targetGame;
        for (GameBoostCommands.KeepAliveApp app : GameBoostCommands.KEEP_ALIVE_CANDIDATES) {
            if (GameBoostCommands.isClosingCandidate(app.packageName, game.packageName)
                    && !keepAlivePackages.contains(app.packageName)
                    && gameHub.isPackageInstalled(app.packageName)) {
                candidates.add(app);
                labels.add(app.label);
            }
        }
        boolean[] checked = new boolean[labels.size()];
        for (int i = 0; i < checked.length; i++) {
            checked[i] = game.closePackages.contains(candidates.get(i).packageName);
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(R.string.boost_close_title)
                .setNegativeButton(android.R.string.cancel, null);
        if (labels.isEmpty()) {
            builder.setMessage(R.string.boost_no_candidates);
        } else {
            builder.setMultiChoiceItems(labels.toArray(new String[0]), checked,
                    (dialog, which, selected) -> checked[which] = selected);
        }
        builder.setPositiveButton(android.R.string.ok, (dialog, which) -> {
            if (!game.packageName.equals(targetGame.packageName)) return;
            Set<String> choices = new HashSet<>();
            for (int i = 0; i < checked.length; i++) {
                if (checked[i]) choices.add(candidates.get(i).packageName);
            }
            targetGame = gameHub.getPreset(game.packageName).withClosePackages(choices)
                    .withBoostSettings(selectedProfile, !choices.isEmpty(), autoDnd, autoApplyOnLaunch);
            gameHub.savePreset(targetGame);
            quietBg = targetGame.quietBg;
            updateProfileAndToggleUi();
        }).show();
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

        ((Button) findViewById(R.id.btnCloseApps)).setText(
                getString(R.string.boost_close_count, targetGame.closePackages.size()));
        btnToggleQuietBg.setText(
                quietBg ? R.string.boost_toggle_quiet_bg_on : R.string.boost_toggle_quiet_bg_off);
        MainActivity.styleSelectableButton(btnToggleQuietBg, quietBg);
        updateKeepAliveButtonText();

        btnToggleAutoDnd.setText(
                autoDnd ? R.string.boost_toggle_auto_dnd_on : R.string.boost_toggle_auto_dnd_off);
        MainActivity.styleSelectableButton(btnToggleAutoDnd, autoDnd);


        btnToggleAutoLaunch.setText(
                autoApplyOnLaunch ? R.string.boost_toggle_auto_launch_on : R.string.boost_toggle_auto_launch_off);
        MainActivity.styleSelectableButton(btnToggleAutoLaunch, autoApplyOnLaunch);

        btnToggleAutoRestore.setText(
                autoRestore ? R.string.boost_toggle_auto_restore_on : R.string.boost_toggle_auto_restore_off);
        MainActivity.styleSelectableButton(btnToggleAutoRestore, autoRestore);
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
        } else if (boostManager.isMonitorUnavailable()) {
            tvShizukuDetail.setText(R.string.boost_monitor_unavailable);
        }
        if (boostManager.isBoostActive() && !boostManager.hasRestoreNotification()) {
            tvShizukuDetail.append(getString(R.string.boost_restore_in_app));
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
        setActionEnabled(btnCompileMlbb, targetReady && !active && !ScreenRecordingService.isCaptureBusy());
        setActionEnabled(btnSwitchBoostGame, !commandRunning && gameHub.getHubGames().size() > 1);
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
