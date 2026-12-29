package net.sourceforge.opencamera.UI;

import android.content.Context;
import android.os.Build;
import android.provider.Settings;

/** IRIS: reads the system animator scale so authored motion can be skipped when the user
 *  turns animations off in Accessibility or Developer options.
 */
public final class IrisMotion {
    private IrisMotion() {
    }

    public static boolean animationsEnabled(Context context) {
        if( context == null )
            return true;
        try {
            float scale;
            if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 ) {
                scale = Settings.Global.getFloat(context.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1.0f);
            }
            else {
                //noinspection deprecation
                scale = Settings.System.getFloat(context.getContentResolver(), Settings.System.ANIMATOR_DURATION_SCALE, 1.0f);
            }
            return scale > 0.0f;
        }
        catch(RuntimeException e) {
            return true;
        }
    }
}
