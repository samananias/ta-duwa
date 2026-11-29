package ph.taduwa.app;

import java.util.HashSet;
import java.util.Set;

/** Keeps only the selected game's currently resumed activity classes, never usage history. */
final class GameDetectionTracker {
    private final String targetPackage;
    private final Set<String> resumedClasses = new HashSet<>();

    GameDetectionTracker(String targetPackage) {
        this.targetPackage = targetPackage;
    }

    void activityChanged(String packageName, String className, boolean resumed) {
        if (!targetPackage.equals(packageName)) {
            return;
        }
        if (resumed) {
            resumedClasses.add(className);
        } else {
            resumedClasses.remove(className);
        }
    }

    boolean isDetected(boolean screenAvailable) {
        return screenAvailable && !resumedClasses.isEmpty();
    }

    void reset() {
        resumedClasses.clear();
    }
}