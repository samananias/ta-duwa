package ph.taduwa.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

/**
 * Handles Quick Restore actions triggered from the active Boost status notification.
 */
public class BoostActionReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        if (!ShizukuBoostManager.ACTION_QUICK_RESTORE.equals(intent.getAction())) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        final PendingResult pendingResult = goAsync();
        ShizukuBoostManager manager = ShizukuBoostManager.getInstance(appContext);
        manager.ensureInitialized();
        manager.restoreSessionTweaks((ok, summary) -> {
            Toast.makeText(
                    appContext,
                    ok ? R.string.toast_boost_restored_from_pop : R.string.toast_boost_restore_failed,
                    Toast.LENGTH_SHORT).show();
            pendingResult.finish();
        });
    }
}
