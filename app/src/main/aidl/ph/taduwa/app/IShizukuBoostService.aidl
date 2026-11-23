package ph.taduwa.app;

interface IShizukuBoostService {
    void destroy() = 16777114;
    int getUid() = 1;
    String runCommand(in String[] argv, int timeoutSeconds) = 2;
}
