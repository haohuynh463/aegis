package vn.hao.phonecontrol;

interface IShellService {
    String exec(String command, int timeoutMs) = 1;
    int uid() = 2;
    String virtualDisplay(String action, String json) = 3;
    void destroy() = 16777114;
}
