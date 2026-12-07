package ph.printshop.pos;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.app.admin.DevicePolicyManager;

/** Uses managed Android lock task only; never launches screen pinning or changes device policy. */
final class ManagedKiosk {
    enum Access { UNAVAILABLE, READY, DEVICE_LOCKED, SCREEN_PINNED, MANAGED_ELSEWHERE, STARTED_HERE }

    private ManagedKiosk() {}
    static Access access(boolean allowed,boolean keyguard,int state,boolean startedHere){
        if(state==ActivityManager.LOCK_TASK_MODE_PINNED)return Access.SCREEN_PINNED;
        if(state==ActivityManager.LOCK_TASK_MODE_LOCKED)
            return startedHere?Access.STARTED_HERE:Access.MANAGED_ELSEWHERE;
        if(state!=ActivityManager.LOCK_TASK_MODE_NONE||!allowed)return Access.UNAVAILABLE;
        return keyguard?Access.DEVICE_LOCKED:Access.READY;
    }
    static Access inspect(Activity activity,boolean startedHere){
        ActivityManager tasks=activity.getSystemService(ActivityManager.class);
        DevicePolicyManager policy=activity.getSystemService(DevicePolicyManager.class);
        KeyguardManager keyguard=activity.getSystemService(KeyguardManager.class);
        if(tasks==null||policy==null||keyguard==null)return Access.UNAVAILABLE;
        return access(policy.isLockTaskPermitted(activity.getPackageName()),
                keyguard.isKeyguardLocked(),tasks.getLockTaskModeState(),startedHere);
    }
}
