package ph.taduwa.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.lang.ref.WeakReference;
import java.util.ArrayList;

public final class LiveSetupActivity extends Activity {
    private LinearLayout body;
    private GamePreset game;
    private Spinner service, quality;
    private EditText server, key;
    private CheckBox portrait, relay;
    private SeekBar gameVolume, micVolume;
    private LiveConfig request;
    private boolean form;
    private static final int PERMISSIONS = 70, CAPTURE = 71;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(getColor(R.color.fiesta_bg));
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(16), dp(18), dp(24));
        body.setFocusableInTouchMode(true);
        scroll.addView(body);
        setContentView(scroll);
        MainActivity.applySystemBarInsetsTo(scroll);
    }

    @Override protected void onResume() {
        super.onResume();
        LiveService.screen = new WeakReference<>(this);
        render();
    }

    @Override protected void onPause() {
        if (LiveService.screen.get() == this) LiveService.screen.clear();
        super.onPause();
    }

    void render() {
        LiveService live = LiveService.active;
        if (live == null && form && !LiveService.busy()) return;
        form = false;
        body.removeAllViews();
        ((ScrollView) body.getParent()).scrollTo(0, 0);
        button("Back to Play Hub", R.drawable.bg_button_secondary, v -> finish());
        title("Manual sharing / Beta");
        if (live != null) {
            controls(live);
        } else if (LiveService.busy()) {
            note("Starting local preview...");
        } else {
            form = true;
            setup();
        }
    }

    private void setup() {
        if (LiveService.lastError != null) warning(LiveService.lastError);
        GameHubStore hub = GameHubStore.getInstance(this);
        game = hub.getSelectedGame();
        if (!hub.isPackageInstalled(game.packageName)) {
            warning("Select an installed game in Play Hub first.");
            return;
        }
        note("Game / " + game.displayName);
        warning("Choose just your game in the Android picker if available. Whole-screen sharing can show other apps, messages and notifications.");
        title("1  /  Destination");
        service = spinner(StreamEndpoint.NAMES);
        note("Use the secure server and key from your creator dashboard. Access depends on your account. Keys are used for this session only.");
        button("Open provider dashboard or guide", R.drawable.bg_button_secondary, v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(StreamEndpoint.GUIDES[platform()])));
            } catch (ActivityNotFoundException e) { toast("Open the provider dashboard in a browser."); }
        });
        server = field("Server URL (rtmps://)", false);
        key = field("Private stream key", true);
        relay = check("I agree to send this stream to Restream for distribution to my linked channels.");
        relay.setVisibility(View.GONE);
        title("2  /  Video");
        quality = spinner(StreamProfile.LABELS);
        TextView estimate = note("");
        portrait = check("Portrait output");
        Runnable update = () -> {
            int q = quality.getSelectedItemPosition();
            StreamProfile p = new StreamProfile(q == 0 ? 2 : q, false, platform());
            estimate.setText(getString(R.string.live_estimate,
                    q == 0 ? getString(R.string.live_auto) + " " : "", StreamProfile.dataMb(p.rate)));
        };
        listen(service, () -> {
            key.setText("");
            server.setText(platform() == 0 ? "rtmps://a.rtmps.youtube.com/live2" : "");
            relay.setChecked(false);
            relay.setVisibility(platform() == 4 ? View.VISIBLE : View.GONE);
            update.run();
        });
        listen(quality, update);
        title("3  /  Audio");
        gameVolume = level("Game", 100);
        micVolume = level("Microphone", 0);
        note("Set a level to zero to switch it off. Some games block sound capture. Voice chat can silence the mic.");
        warning("Preview stays on your phone. The game will open. After a few seconds, tap the TaDuwa notification to review your selection.");
        button("Preview on this phone", R.drawable.bg_button_primary, v -> prepare());
    }

    private void prepare() {
        if (platform() == 4 && !relay.isChecked()) { toast("Review Restream distribution first."); return; }
        try {
            request = new LiveConfig(game, platform(),
                    StreamEndpoint.create(platform(), server.getText().toString(), key.getText().toString()),
                    quality.getSelectedItemPosition(), portrait.isChecked(), gameVolume.getProgress(), micVolume.getProgress());
        } catch (IllegalArgumentException invalid) { toast(invalid.getMessage()); return; }
        ArrayList<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.POST_NOTIFICATIONS);
        if (request.audio() && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.RECORD_AUDIO);
        if (missing.isEmpty()) consent();
        else requestPermissions(missing.toArray(new String[0]), PERMISSIONS);
    }

    private void consent() {
        if (request == null) return;
        if (!ScreenRecordingService.canNotify(this, LiveService.CHANNEL)) {
            toast("Enable TaDuwa notifications for live controls.");
            request = null;
            return;
        }
        if (request.audio() && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            toast("Allow audio or set both levels to zero.");
            request = null;
            return;
        }
        startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(), CAPTURE);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (code == PERMISSIONS) consent();
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != CAPTURE || request == null) return;
        if (result == RESULT_OK && data != null) {
            key.setText("");
            server.setText("");
            if (!LiveService.begin(this, request, data)) toast("End other captures first.");
            else form = false;
        }
        request = null;
    }

    private void controls(LiveService live) {
        LiveConfig c = live.config;
        note(c.label() + "\n" + live.summary());
        button("Stop sharing", R.drawable.bg_button_stop, v -> live.end(null));
        if (live.withMic()) button(live.muted() ? "Unmute" : "Mute", R.drawable.bg_button_secondary,
                v -> live.mute(!live.muted()));
        if (!live.gate.reviewing()) return;
        title("Local preview");
        ImageView still = add(new ImageView(this));
        still.setAdjustViewBounds(true);
        still.setMaxHeight(dp(300));
        still.setImageBitmap(live.preview);
        still.setContentDescription("Captured preview. Verify the game before sharing.");
        note("Requested game / " + c.game().displayName + "\nGame sound " + c.gameVolume()
                + "%   /   Mic " + c.micVolume() + "%");
        warning("TaDuwa cannot verify what Android will share. If you selected the whole screen, viewers can see other apps, passwords and notifications. This still only shows one moment. Stop if the picture is blank or wrong.");
        CheckBox accept = check("I checked the preview and accept the risk of sharing my screen with " + c.label() + ".");
        Button go = button("Go live", R.drawable.bg_button_primary, v -> live.confirm(this, accept.isChecked()));
        go.setEnabled(false);
        accept.setOnCheckedChangeListener((v, checked) -> go.setEnabled(checked));
    }

    private int platform() { return service.getSelectedItemPosition(); }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    private <T extends View> T add(T view) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(10);
        body.addView(view, params);
        return view;
    }
    private TextView note(String text) {
        TextView label = add(new TextView(this));
        label.setTextColor(getColor(R.color.fiesta_ink));
        label.setTextSize(15);
        label.setText(text);
        return label;
    }
    private void title(String text) {
        TextView heading = note(text);
        heading.setTextSize(22);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setAccessibilityHeading(true);
    }
    private void warning(String text) {
        TextView label = note(text);
        label.setBackgroundColor(getColor(R.color.fiesta_warning));
        label.setPadding(dp(12), dp(12), dp(12), dp(12));
    }
    private Button button(String label, int background, View.OnClickListener press) {
        Button button = add(new Button(this));
        button.setBackgroundResource(background);
        button.setTextColor(getColor(R.color.fiesta_ink));
        button.setText(label);
        button.setAllCaps(false);
        button.setOnClickListener(press);
        return button;
    }
    private Spinner spinner(String[] options) {
        Spinner spinner = add(new Spinner(this));
        spinner.setMinimumHeight(dp(48));
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, options));
        return spinner;
    }
    private void listen(Spinner spinner, Runnable changed) {
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int i, long id) { changed.run(); }
            public void onNothingSelected(AdapterView<?> parent) {}
        });
    }
    private EditText field(String hint, boolean secret) {
        EditText field = add(new EditText(this));
        field.setHint(hint);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | (secret
                ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_VARIATION_URI));
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setSaveEnabled(false);
        return field;
    }
    private CheckBox check(String text) {
        CheckBox box = add(new CheckBox(this));
        box.setText(text);
        box.setTextColor(getColor(R.color.fiesta_ink));
        return box;
    }
    private SeekBar level(String name, int initial) {
        TextView label = note(getString(R.string.live_volume, name, initial));
        SeekBar bar = add(new SeekBar(this));
        bar.setContentDescription(name);
        bar.setMax(100);
        bar.setProgress(initial);
        bar.setMinimumHeight(dp(44));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar v, int level, boolean user) {
                label.setText(getString(R.string.live_volume, name, level));
            }
            public void onStartTrackingTouch(SeekBar v) {}
            public void onStopTrackingTouch(SeekBar v) {}
        });
        return bar;
    }
}
