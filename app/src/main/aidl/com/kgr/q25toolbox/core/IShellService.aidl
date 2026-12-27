package com.kgr.q25toolbox.core;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;

/** Runs in a privileged process: started by Shizuku as the shell user, or by libsu as root. */
interface IShellService {
    /** Called by Shizuku when the service is removed (fixed transaction code). */
    void destroy() = 16777114;

    /** Runs [cmd] in sh. The pipe carries stdout and stderr, then a last line with the exit code. */
    ParcelFileDescriptor run(String cmd) = 1;

    // Recents: see TaskCalls.
    List<Bundle> tasks(int userId) = 2;
    /** Null if there is none. Without a picture when it is still the one the caller has, [knownId]. */
    Bundle snapshot(int taskId, long knownId) = 3;
    boolean openTask(int taskId) = 4;
    void closeTasks(in int[] taskIds, in String[] stopPackages, int userId) = 5;
}
