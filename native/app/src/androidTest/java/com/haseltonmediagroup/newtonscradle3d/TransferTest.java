package com.haseltonmediagroup.newtonscradle3d;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;

/** Exercises the same JNI engine and fixed time step used by the review APK. */
public class TransferTest extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            float[] one = transfer(1);
            float[] two = transfer(2);
            String travel = "One-ball travel " + one[0] + ", " + one[1]
                    + ". Two-ball travel " + two[0] + ", " + two[1];
            if (one[1] < 1f || two[0] < .8f || two[1] < 1f || two[0] < one[0] + .4f)
                throw new AssertionError(travel);
            result.putString("transfer", "PASS. " + travel);
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("transfer", "FAIL. " + error);
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private float[] transfer(int count) {
        if (NewtonPhysics.nativeCreate() == 0) throw new IllegalStateException("Engine startup failed");
        try {
            for (int i = 0; i < count; i++) NewtonPhysics.nativeSetAngle(i, -.74f);
            for (int i = 0; i < count; i++) NewtonPhysics.nativeRelease(i, 0f);
            float[] state = new float[15], peak = new float[2];
            for (int i = 0; i < 235; i++) {
                NewtonPhysics.nativeStep(1f / 120f, state);
                peak[0] = Math.max(peak[0], state[9] - .98f);
                peak[1] = Math.max(peak[1], state[12] - 1.96f);
            }
            return peak;
        } finally { NewtonPhysics.nativeDestroy(); }
    }
}
