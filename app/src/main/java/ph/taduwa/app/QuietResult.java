package ph.taduwa.app;

import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Only explicitly selected, installed third-party packages may be stopped. */
final class QuietResult {
    static final int DEADLINE_SKIPPED = -6;
    enum Status { SKIPPED, APPLIED, PARTIAL, FAILED, TIMED_OUT }

    final Status status;
    final int attempted;
    final int succeeded;

    private QuietResult(Status status, int attempted, int succeeded) {
        this.status = status;
        this.attempted = attempted;
        this.succeeded = succeeded;
    }

    String summary() {
        return "Apps to close: " + status + " (" + succeeded + "/" + attempted + " commands succeeded)";
    }

    static <E extends Exception> QuietResult run(Set<String> approved, String self, String game,
            Supplier<Set<String>> keepAlive, BooleanSupplier canContinue,
            GameBoostCommands.CommandExecutor<E> execute) {
        if (GameBoostCommands.filterQuietTargets(approved, self, keepAlive.get(), game, approved).isEmpty()) {
            return new QuietResult(Status.SKIPPED, 0, 0);
        }
        if (!canContinue.getAsBoolean()) return new QuietResult(Status.TIMED_OUT, 0, 0);
        GameBoostCommands.CommandResult list;
        try {
            list = execute.run(new String[] { "pm", "list", "packages", "-3", "--user", "current" });
        } catch (Exception disconnected) {
            return new QuietResult(Status.FAILED, 0, 0);
        }
        if (!canContinue.getAsBoolean() || list.exitCode == -2 || list.exitCode == DEADLINE_SKIPPED) {
            return new QuietResult(Status.TIMED_OUT, 0, 0);
        }
        if (!list.isSuccess()) return new QuietResult(Status.FAILED, 0, 0);
        Set<String> installed = new HashSet<>();
        for (String line : list.output.split("\n")) {
            if (line.startsWith("package:")) installed.add(line.substring(8).trim());
        }
        int attempts = 0;
        int successes = 0;
        for (String pkg : GameBoostCommands.filterQuietTargets(installed, self, keepAlive.get(), game, approved)) {
            if (keepAlive.get().contains(pkg)) continue;
            if (!canContinue.getAsBoolean()) return new QuietResult(Status.TIMED_OUT, attempts, successes);
            GameBoostCommands.CommandResult result;
            try {
                result = execute.run(GameBoostCommands.buildForceStopCommand(pkg));
            } catch (Exception disconnected) {
                return new QuietResult(successes == 0 ? Status.FAILED : Status.PARTIAL, attempts + 1, successes);
            }
            if (result.exitCode == DEADLINE_SKIPPED) return new QuietResult(Status.TIMED_OUT, attempts, successes);
            attempts++;
            if (result.exitCode == -2) return new QuietResult(Status.TIMED_OUT, attempts, successes);
            if (result.isSuccess()) successes++;
        }
        Status status = attempts == 0 ? Status.SKIPPED : successes == 0 ? Status.FAILED
                : successes == attempts ? Status.APPLIED : Status.PARTIAL;
        return new QuietResult(status, attempts, successes);
    }
}
