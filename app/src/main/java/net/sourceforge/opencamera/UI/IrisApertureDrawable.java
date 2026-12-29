package net.sourceforge.opencamera.UI;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.animation.DecelerateInterpolator;

import net.sourceforge.opencamera.R;

/**
 * IRIS overdrive shutter. A machined ring around a six-blade iris.
 *
 * Photo mode: the blades sit open at rest, close when the button is pressed,
 * and snap open with an amber ripple when the finger lifts.
 * Video mode: the iris becomes a record key - white square at rest, pulsing
 * red square while recording.
 *
 * All motion is short and mechanical (no bounce). The drawable keeps no
 * reference to its Context so running animators cannot leak the activity.
 */
public class IrisApertureDrawable extends Drawable {
    public static final int MODE_PHOTO = 0;
    public static final int MODE_VIDEO = 1;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path aperture_path = new Path();
    private final float [] vx = new float[6];
    private final float [] vy = new float[6];

    private final float density;
    private final int color_text;
    private final int color_accent;
    private final int color_record;

    private int mode = MODE_PHOTO;
    private boolean recording;
    private boolean pressed;
    private float closed;      // 0 = open, 1 = closed
    private float intro = 1.0f; // 1 = closed, animates to 0 once at start
    private float pulse;        // ripple energy after a press, 1 -> 0
    private float record_pulse; // 0..1 breathing while recording

    private ValueAnimator blade_anim;
    private ValueAnimator intro_anim;
    private ValueAnimator pulse_anim;
    private ValueAnimator record_anim;
    private final boolean animations_enabled;

    public IrisApertureDrawable(Context context) {
        density = context.getResources().getDisplayMetrics().density;
        color_text = context.getResources().getColor(R.color.iris_text);
        color_accent = context.getResources().getColor(R.color.iris_accent);
        color_record = context.getResources().getColor(R.color.iris_record);
        animations_enabled = IrisMotion.animationsEnabled(context);
        if( !animations_enabled ) {
            intro = 0.0f;
        }
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    private float dp(float value) {
        return value * density + 0.5f;
    }

    @Override
    public int getIntrinsicWidth() {
        return (int) dp(100.0f);
    }

    @Override
    public int getIntrinsicHeight() {
        return (int) dp(100.0f);
    }

    /** Plays the one-time opening of the blades (app start). */
    public void playIntro() {
        if( !animations_enabled ) {
            intro = 0.0f;
            invalidateSelf();
            return;
        }
        if( intro_anim != null && intro_anim.isRunning() )
            return;
        intro = 1.0f;
        intro_anim = ValueAnimator.ofFloat(1.0f, 0.0f);
        intro_anim.setDuration(520L);
        intro_anim.setInterpolator(new DecelerateInterpolator(1.6f));
        intro_anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animator) {
                intro = (Float) animator.getAnimatedValue();
                invalidateSelf();
            }
        });
        intro_anim.start();
    }

    public void setMode(int new_mode) {
        if( new_mode != mode ) {
            mode = new_mode;
            pulse = 0.0f;
            invalidateSelf();
        }
    }

    public void setRecording(boolean new_recording) {
        if( new_recording == recording )
            return;
        recording = new_recording;
        if( recording ) {
            animateBladesTo(0.0f, 120L);
            startRecordPulse();
        }
        else {
            stopRecordPulse();
            record_pulse = 0.0f;
        }
        invalidateSelf();
    }

    /** Called when the finger lifts: the blades snap open with a ripple of amber. */
    public void snap() {
        if( !animations_enabled ) {
            pulse = 0.0f;
            closed = 0.0f;
            if( pulse_anim != null )
                pulse_anim.cancel();
            if( blade_anim != null )
                blade_anim.cancel();
            invalidateSelf();
            return;
        }
        if( pulse_anim != null )
            pulse_anim.cancel();
        pulse_anim = ValueAnimator.ofFloat(1.0f, 0.0f);
        pulse_anim.setDuration(280L);
        pulse_anim.setInterpolator(new DecelerateInterpolator(2.0f));
        pulse_anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animator) {
                pulse = (Float) animator.getAnimatedValue();
                invalidateSelf();
            }
        });
        pulse_anim.start();
        animateBladesTo(0.0f, 240L);
    }

    private void animateBladesTo(float target, long duration) {
        if( blade_anim != null )
            blade_anim.cancel();
        if( !animations_enabled || Math.abs(closed - target) < 0.001f ) {
            closed = target;
            invalidateSelf();
            return;
        }
        blade_anim = ValueAnimator.ofFloat(closed, target);
        blade_anim.setDuration(duration);
        blade_anim.setInterpolator(target > closed ? new DecelerateInterpolator(1.4f) : new DecelerateInterpolator(1.6f));
        blade_anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animator) {
                closed = (Float) animator.getAnimatedValue();
                invalidateSelf();
            }
        });
        blade_anim.start();
    }

    private void startRecordPulse() {
        stopRecordPulse();
        if( !animations_enabled )
            return;
        record_anim = ValueAnimator.ofFloat(0.0f, 1.0f);
        record_anim.setDuration(700L);
        record_anim.setRepeatCount(ValueAnimator.INFINITE);
        record_anim.setRepeatMode(ValueAnimator.REVERSE);
        record_anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animator) {
                record_pulse = (Float) animator.getAnimatedValue();
                invalidateSelf();
            }
        });
        record_anim.start();
    }

    private void stopRecordPulse() {
        if( record_anim != null ) {
            record_anim.cancel();
            record_anim.removeAllUpdateListeners();
            record_anim.removeAllListeners();
            record_anim = null;
        }
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        invalidateSelf();
    }

    @Override
    public boolean isStateful() {
        return true;
    }

    @Override
    protected boolean onStateChange(int[] stateSet) {
        boolean is_pressed = false;
        for(int state : stateSet) {
            if( state == android.R.attr.state_pressed ) {
                is_pressed = true;
                break;
            }
        }
        if( is_pressed != pressed ) {
            pressed = is_pressed;
            if( pressed ) {
                animateBladesTo(1.0f, 90L);
            }
            else {
                animateBladesTo(0.0f, 180L);
            }
        }
        return true;
    }

    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        if( !visible ) {
            stopRecordPulse();
        }
        else if( recording ) {
            startRecordPulse();
        }
        return super.setVisible(visible, restart);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if( b.width() <= 0 || b.height() <= 0 )
            return;
        final float cx = b.left + b.width() / 2.0f;
        final float cy = b.top + b.height() / 2.0f;
        final float radius = Math.min(b.width(), b.height()) / 2.0f - dp(1.5f);
        if( radius <= 0 )
            return;

        final boolean signalling = pressed || pulse > 0.05f;
        final int ring_color = recording ? color_record : (signalling ? color_accent : color_text);

        // outer ring
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(dp(2.5f));
        paint.setColor(ring_color);
        if( recording )
            paint.setAlpha((int) (185 + 70 * record_pulse));
        canvas.drawCircle(cx, cy, radius, paint);
        paint.setAlpha(255);

        // faint inner machined hairline
        paint.setStrokeWidth(dp(1.0f));
        paint.setColor(recording ? color_record : color_text);
        paint.setAlpha(64);
        canvas.drawCircle(cx, cy, radius * 0.68f, paint);
        paint.setAlpha(255);

        if( mode == MODE_PHOTO ) {
            drawAperture(canvas, cx, cy, radius, signalling);
        }
        else {
            drawRecordKey(canvas, cx, cy, radius);
        }

        // snap ripple after a press
        if( pulse > 0.01f ) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.5f));
            paint.setColor(color_accent);
            paint.setAlpha((int) (150 * pulse));
            canvas.drawCircle(cx, cy, radius * (1.0f + 0.16f * (1.0f - pulse)), paint);
            paint.setAlpha(255);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawAperture(Canvas canvas, float cx, float cy, float radius, boolean signalling) {
        // blades close (t -> 1) when pressed or during the intro
        final float t = Math.max(closed, intro);
        final float inner = radius * (0.60f - 0.50f * t);
        final float rotation = (float) Math.toRadians(60.0f * t);
        final float outer = radius * 0.96f;

        for(int i=0; i<6; i++) {
            double angle = rotation + i * Math.PI / 3.0;
            vx[i] = cx + (float) (inner * Math.cos(angle));
            vy[i] = cy + (float) (inner * Math.sin(angle));
        }

        aperture_path.reset();
        aperture_path.moveTo(vx[0], vy[0]);
        for(int i=1; i<6; i++)
            aperture_path.lineTo(vx[i], vy[i]);
        aperture_path.close();

        final int fill_color = signalling ? color_accent : color_text;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fill_color);
        canvas.drawPath(aperture_path, paint);

        // six blade edges: each hexagon corner extends along the previous edge to the ring
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2.0f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(fill_color);
        for(int i=0; i<6; i++) {
            int prev = (i + 5) % 6;
            float dx = vx[i] - vx[prev];
            float dy = vy[i] - vy[prev];
            float len = (float) Math.hypot(dx, dy);
            if( len < 0.0001f )
                continue;
            dx /= len;
            dy /= len;
            // intersect v + L*d with the circle of radius outer around (cx, cy)
            float rx = vx[i] - cx;
            float ry = vy[i] - cy;
            float b = rx * dx + ry * dy;
            float c = rx * rx + ry * ry - outer * outer;
            float disc = b * b - c;
            if( disc < 0 )
                continue;
            float reach = -b + (float) Math.sqrt(disc);
            canvas.drawLine(vx[i], vy[i], vx[i] + reach * dx, vy[i] + reach * dy, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawRecordKey(Canvas canvas, float cx, float cy, float radius) {
        float half = radius * (recording ? 0.30f : 0.34f);
        if( recording )
            half *= (0.92f + 0.08f * record_pulse);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(recording ? color_record : color_text);
        canvas.drawRoundRect(cx - half, cy - half, cx + half, cy + half, dp(4.0f), dp(4.0f), paint);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
