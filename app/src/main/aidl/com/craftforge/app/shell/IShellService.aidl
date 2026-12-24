package com.craftforge.app.shell;

interface IShellService {
    /** Номер цього методу визначає Shizuku. */
    void destroy() = 16777114;

    Bundle exec(String command, long timeoutSec) = 1;
}
