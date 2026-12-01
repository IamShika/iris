package net.sourceforge.opencamera.CameraController;

import net.sourceforge.opencamera.MyDebug;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.RggbChannelVector;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.location.Location;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.Range;
import android.util.SizeF;
import android.view.Surface;
import android.view.SurfaceHolder;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.camera.camera2.interop.Camera2CameraInfo;
import androidx.camera.camera2.interop.Camera2Interop;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraControl;
import androidx.camera.core.CameraFilter;
import androidx.camera.core.CameraInfo;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.FocusMeteringResult;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.core.SurfaceOrientedMeteringPointFactory;
import androidx.camera.core.SurfaceRequest;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.ProcessLifecycleOwner;

import com.google.common.util.concurrent.ListenableFuture;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Provides support using Google's CameraX API (androidx.camera.*).
 *
 *  CameraX sits on top of Camera2, so manual controls are reached through
 *  Camera2Interop: capture request options are attached to the Preview and
 *  ImageCapture use cases, and the use cases are rebuilt when a manual setting
 *  changes (CameraX has no mutable per-request API).
 *
 *  Video recording is NOT supported through this controller - CameraX owns its own
 *  encoder and cannot feed a MediaRecorder surface, which is what the rest of the
 *  app expects. Preview falls back to the Camera2 controller when video mode is
 *  requested (see Preview.openCameraCore()).
 */
@RequiresApi(api = Build.VERSION_CODES.LOLLIPOP)
public class CameraControllerX extends CameraController {
	private static final String TAG = "CameraControllerX";

	private final Context context;
	private final ErrorCallback camera_error_cb;
	private final Handler main_handler;

	// CameraX objects
	private ProcessCameraProvider camera_provider;
	private Camera camera;
	private Preview preview_use_case;
	private ImageCapture image_capture;
	private CameraSelector camera_selector;
	private String camera_id_s;

	// camera characteristics (via Camera2, for the feature list and manual ranges)
	private CameraCharacteristics characteristics;

	// preview surface
	private SurfaceTexture preview_texture;
	private SurfaceHolder preview_holder;
	private Surface provided_surface;
	private volatile boolean preview_running;
	private volatile boolean first_frame_received;

	// settings that don't need a rebuild
	private String flash_value = "flash_off";
	private String focus_value = "continuous-picture";
	private String scene_mode = SCENE_MODE_DEFAULT;
	private String color_effect = COLOR_EFFECT_DEFAULT;
	private String white_balance = WHITE_BALANCE_DEFAULT;
	private String antibanding = ANTIBANDING_DEFAULT;
	private boolean video_stabilization;
	private boolean shutter_sound_enabled = true;
	private boolean recording_hint;
	private boolean ae_lock;
	private boolean want_burst;
	private int burst_n_images;
	private boolean burst_for_noise_reduction;
	private int jpeg_quality = 90;
	private int zoom_index;
	private int max_zoom = 0;
	private List<Integer> zoom_ratios;
	private int exposure_compensation;
	private int rotation; // exif orientation 0-3
	private int display_orientation;
	private Location location;
	private List<Area> focus_areas;
	private List<Area> metering_areas;
	private FaceDetectionListener face_detection_listener;
	private ContinuousFocusMoveCallback continuous_focus_move_cb;
	private boolean capture_follows_autofocus_hint;
	private int preview_fps_min, preview_fps_max;

	// settings that require rebuilding the use cases (they become capture request options)
	private boolean manual_iso;
	private int iso = 100;
	private boolean exposure_time_set;
	private long exposure_time = EXPOSURE_TIME_DEFAULT;
	private boolean focus_distance_set;
	private float focus_distance;
	private int wb_temperature; // 0 means auto
	private Size preview_size;
	private Size picture_size;

	private final ExecutorService camera_executor = Executors.newSingleThreadExecutor();

	public CameraControllerX(Context context, int cameraId, final ErrorCallback camera_error_cb) throws CameraControllerException {
		super(cameraId);
		if( MyDebug.LOG ) {
			Log.d(TAG, "create new CameraControllerX: " + cameraId);
		}
		this.context = context;
		this.camera_error_cb = camera_error_cb;
		this.main_handler = new Handler(Looper.getMainLooper());

		CameraManager manager = (CameraManager)context.getSystemService(Context.CAMERA_SERVICE);
		try {
			String[] ids = manager.getCameraIdList();
			if( cameraId < 0 || cameraId >= ids.length )
				throw new CameraControllerException();
			this.camera_id_s = ids[cameraId];
			this.characteristics = manager.getCameraCharacteristics(this.camera_id_s);
		}
		catch(CameraControllerException e) {
			throw e;
		}
		catch(Throwable e) {
			if( MyDebug.LOG )
				Log.e(TAG, "failed to read camera characteristics");
			e.printStackTrace();
			throw new CameraControllerException();
		}

		this.camera_selector = new CameraSelector.Builder()
				.addCameraFilter(new CameraFilter() {
					@NonNull
					@Override
					public List<CameraInfo> filter(@NonNull List<CameraInfo> cameraInfos) {
						List<CameraInfo> result = new ArrayList<>();
						for(CameraInfo info : cameraInfos) {
							try {
								if( camera_id_s.equals(Camera2CameraInfo.from(info).getCameraId()) ) {
									result.add(info);
								}
							}
							catch(Throwable e) {
								// ignore cameras we can't query
							}
						}
						return result;
					}
				})
				.build();

		// make sure the provider can be reached - fails fast if CameraX isn't usable here
		try {
			ProcessCameraProvider.getInstance(context).get(5, TimeUnit.SECONDS);
		}
		catch(Throwable e) {
			if( MyDebug.LOG )
				Log.e(TAG, "failed to obtain ProcessCameraProvider");
			e.printStackTrace();
			throw new CameraControllerException();
		}
	}

	@Override
	public String getAPI() {
		return "CameraX";
	}

	@Override
	public void onError() {
		if( camera_error_cb != null )
			camera_error_cb.onError();
	}

	// ------------------------------------------------------------------
	// feature list
	// ------------------------------------------------------------------

	@Override
	public CameraFeatures getCameraFeatures() throws CameraControllerException {
		if( MyDebug.LOG )
			Log.d(TAG, "getCameraFeatures()");
		CameraFeatures camera_features = new CameraFeatures();
		try {
			StreamConfigurationMap configs = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);

			// picture sizes
			camera_features.picture_sizes = new ArrayList<>();
			android.util.Size[] jpeg_sizes = configs != null ? configs.getOutputSizes(android.graphics.ImageFormat.JPEG) : null;
			if( jpeg_sizes != null ) {
				for(android.util.Size s : jpeg_sizes) {
					camera_features.picture_sizes.add(new Size(s.getWidth(), s.getHeight()));
				}
			}
			if( camera_features.picture_sizes.isEmpty() ) {
				camera_features.picture_sizes.add(new Size(1920, 1080));
			}
			Collections.sort(camera_features.picture_sizes, new SizeSorter());

			// preview sizes
			camera_features.preview_sizes = new ArrayList<>();
			android.util.Size[] preview_sizes = configs != null ? configs.getOutputSizes(SurfaceTexture.class) : null;
			if( preview_sizes != null ) {
				for(android.util.Size s : preview_sizes) {
					camera_features.preview_sizes.add(new Size(s.getWidth(), s.getHeight()));
				}
			}
			if( camera_features.preview_sizes.isEmpty() ) {
				camera_features.preview_sizes.addAll(camera_features.picture_sizes);
			}
			Collections.sort(camera_features.preview_sizes, new SizeSorter());

			// video sizes: reported for information only (recording uses the Camera2 controller)
			camera_features.video_sizes = new ArrayList<>();
			android.util.Size[] video_sizes = configs != null ? configs.getOutputSizes(MediaRecorder.class) : null;
			if( video_sizes != null ) {
				for(android.util.Size s : video_sizes) {
					camera_features.video_sizes.add(new Size(s.getWidth(), s.getHeight()));
				}
			}
			if( camera_features.video_sizes.isEmpty() ) {
				camera_features.video_sizes.addAll(camera_features.picture_sizes);
			}
			Collections.sort(camera_features.video_sizes, new SizeSorter());
			camera_features.video_sizes_high_speed = null;

			// flash
			camera_features.supported_flash_values = new ArrayList<>();
			camera_features.supported_flash_values.add("flash_off");
			Boolean flash_available = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
			if( flash_available != null && flash_available ) {
				camera_features.supported_flash_values.add("flash_auto");
				camera_features.supported_flash_values.add("flash_on");
				camera_features.supported_flash_values.add("flash_torch");
			}

			// focus
			camera_features.supported_focus_values = new ArrayList<>();
			Float min_focus_distance = characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
			camera_features.minimum_focus_distance = min_focus_distance != null ? min_focus_distance : 0.0f;
			int[] af_modes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
			boolean has_af = af_modes != null && af_modes.length > 0;
			if( has_af ) {
				camera_features.supported_focus_values.add("auto");
				camera_features.supported_focus_values.add("continuous-picture");
				camera_features.supported_focus_values.add("continuous-video");
				if( camera_features.minimum_focus_distance > 0.0f ) {
					camera_features.supported_focus_values.add("manual");
				}
				camera_features.supported_focus_values.add("macro");
				camera_features.supported_focus_values.add("infinity");
			}
			else {
				camera_features.supported_focus_values.add("fixed");
			}

			// iso / exposure time
			Range<Integer> iso_range = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
			camera_features.supports_iso_range = iso_range != null;
			camera_features.min_iso = iso_range != null ? iso_range.getLower() : 0;
			camera_features.max_iso = iso_range != null ? iso_range.getUpper() : 0;

			Range<Long> exposure_range = characteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
			camera_features.supports_exposure_time = exposure_range != null;
			camera_features.min_exposure_time = exposure_range != null ? exposure_range.getLower() : 0;
			camera_features.max_exposure_time = exposure_range != null ? exposure_range.getUpper() : 0;

			// exposure compensation
			Range<Integer> compensation_range = null;
			try {
				compensation_range = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
			}
			catch(Throwable e) {
				// ignore
			}
			if( compensation_range != null ) {
				camera_features.min_exposure = compensation_range.getLower();
				camera_features.max_exposure = compensation_range.getUpper();
			}
			android.util.Rational step = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
			camera_features.exposure_step = step != null ? step.floatValue() : 1.0f;

			// zoom
			Float max_digital_zoom = characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
			float max_ratio = max_digital_zoom != null ? Math.max(1.0f, max_digital_zoom) : 1.0f;
			camera_features.is_zoom_supported = max_ratio > 1.0f;
			if( camera_features.is_zoom_supported ) {
				zoom_ratios = new ArrayList<>();
				zoom_ratios.add(100); // 1x
				float[] steps = {1.5f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 8.0f, 10.0f};
				for(float step_ratio : steps) {
					if( step_ratio <= max_ratio )
						zoom_ratios.add(Math.round(step_ratio * 100));
				}
				if( Math.round(max_ratio * 100) > zoom_ratios.get(zoom_ratios.size() - 1) )
					zoom_ratios.add(Math.round(max_ratio * 100));
				camera_features.max_zoom = zoom_ratios.size() - 1;
				camera_features.zoom_ratios = zoom_ratios;
				this.max_zoom = camera_features.max_zoom;
				this.zoom_ratios = zoom_ratios;
			}
			else {
				camera_features.max_zoom = 0;
				camera_features.zoom_ratios = null;
			}

			// white balance
			camera_features.supports_white_balance_temperature = true;
			camera_features.min_temperature = 2000;
			camera_features.max_temperature = 9000;

			// misc
			camera_features.supports_face_detection = false;
			camera_features.max_num_focus_areas = 1;
			camera_features.is_exposure_lock_supported = true;
			camera_features.is_video_stabilization_supported = false; // CameraX doesn't expose this to us
			camera_features.is_photo_video_recording_supported = false;
			camera_features.can_disable_shutter_sound = false;
			camera_features.tonemap_max_curve_points = 0;
			camera_features.supports_tonemap_curve = false;
			camera_features.supports_expo_bracketing = false;
			camera_features.max_expo_bracketing_n_images = 0;
			camera_features.supports_raw = false;
			camera_features.supports_burst = true;

			// angle of view
			try {
				float[] focal_lengths = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
				android.util.SizeF sensor_size = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
				android.util.Size full_size = configs != null ? configs.getOutputSizes(android.graphics.ImageFormat.JPEG)[0] : new android.util.Size(4000, 3000);
				if( focal_lengths != null && focal_lengths.length > 0 && sensor_size != null ) {
					double focal = focal_lengths[0];
					float width = sensor_size.getWidth();
					float height = sensor_size.getHeight();
					// if the sensor is reported portrait, swap
					if( height > width ) {
						float tmp = width;
						width = height;
						height = tmp;
					}
					camera_features.view_angle_x = (float)(2.0 * Math.toDegrees(Math.atan(width / (2.0 * focal))));
					camera_features.view_angle_y = (float)(2.0 * Math.toDegrees(Math.atan(height / (2.0 * focal))));
				}
				else {
					camera_features.view_angle_x = 65.0f;
					camera_features.view_angle_y = 40.0f;
				}
			}
			catch(Throwable e) {
				camera_features.view_angle_x = 65.0f;
				camera_features.view_angle_y = 40.0f;
			}
		}
		catch(Throwable e) {
			if( MyDebug.LOG )
				Log.e(TAG, "failed to read camera features");
			e.printStackTrace();
			throw new CameraControllerException();
		}
		return camera_features;
	}

	// ------------------------------------------------------------------
	// use case construction
	// ------------------------------------------------------------------

	private CameraControl getControl() {
		return camera != null ? camera.getCameraControl() : null;
	}

	private int surfaceRotation() {
		// 'rotation' holds the exif orientation 0..3 used by the rest of the app
		switch( rotation ) {
			case 1: return Surface.ROTATION_90;
			case 2: return Surface.ROTATION_180;
			case 3: return Surface.ROTATION_270;
			default: return Surface.ROTATION_0;
		}
	}

	private void applyRequestOptions(Preview.Builder preview_builder, ImageCapture.Builder capture_builder) {
		Camera2Interop.Extender<Preview> ep = new Camera2Interop.Extender<>(preview_builder);
		Camera2Interop.Extender<ImageCapture> ei = capture_builder != null ? new Camera2Interop.Extender<>(capture_builder) : null;

		if( manual_iso || exposure_time_set ) {
			ep.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF);
			long exposure = exposure_time_set ? exposure_time : EXPOSURE_TIME_DEFAULT;
			ep.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure);
			if( manual_iso ) {
				ep.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso);
			}
			if( ei != null ) {
				ei.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF);
				ei.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure);
				if( manual_iso ) {
					ei.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso);
				}
			}
		}

		if( ae_lock ) {
			ep.setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true);
			if( ei != null )
				ei.setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true);
		}

		if( focus_distance_set || "manual".equals(focus_value) ) {
			ep.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
			ep.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, focus_distance);
			if( ei != null ) {
				ei.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
				ei.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, focus_distance);
			}
		}
		else if( "infinity".equals(focus_value) ) {
			ep.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
			ep.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, 0.0f);
			if( ei != null ) {
				ei.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
				ei.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, 0.0f);
			}
		}

		if( !focus_distance_set && !"manual".equals(focus_value) && !"infinity".equals(focus_value) ) {
			ep.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, af_mode);
			if( ei != null )
				ei.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, af_mode);
		}

		if( wb_temperature > 0 ) {
			float[] gains = kelvinToGains(wb_temperature);
			RggbChannelVector vector = new RggbChannelVector(gains[0], gains[1], gains[2], gains[1]);
			ep.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF);
			ep.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX);
			ep.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_GAINS, vector);
			if( ei != null ) {
				ei.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF);
				ei.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX);
				ei.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_GAINS, vector);
			}
		}

		if( preview_fps_max > 0 ) {
			Range<Integer> fps_range = new Range<>(preview_fps_min, preview_fps_max);
			ep.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps_range);
			if( ei != null )
				ei.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps_range);
		}
	}

	/** Converts a colour temperature to relative RGB gains (normalised so green is 1.0).
	 *  Uses Tanner Helland's black body approximation - good enough for a viewfinder preview,
	 *  it is not a colour-managed transform.
	 */
	private static float[] kelvinToGains(int kelvin) {
		double temp = kelvin / 100.0;
		double red, green, blue;

		if( temp <= 66 ) {
			red = 255;
			green = 99.4708025861 * Math.log(temp) - 161.1195681661;
			blue = temp <= 19 ? 0 : 138.5177312231 * Math.log(temp - 10) - 305.0447927307;
		}
		else {
			red = 329.698727446 * Math.pow(temp - 60, -0.1332047592);
			green = 288.1221695283 * Math.pow(temp - 60, -0.0755148492);
			blue = 255;
		}

		red = Math.max(1.0, Math.min(255.0, red));
		green = Math.max(1.0, Math.min(255.0, green));
		blue = Math.max(1.0, Math.min(255.0, blue));

		// normalise so that green == 1, and keep the overall level at 1
		float r = (float)(red / green);
		float b = (float)(blue / green);
		return new float[]{r, 1.0f, b};
	}

	private void runOnMainSync(Runnable runnable) {
		if( Looper.myLooper() == Looper.getMainLooper() ) {
			runnable.run();
			return;
		}
		final CountDownLatch latch = new CountDownLatch(1);
		main_handler.post(new Runnable() {
			@Override
			public void run() {
				try {
					runnable.run();
				}
				finally {
					latch.countDown();
				}
			}
		});
		try {
			latch.await(5, TimeUnit.SECONDS);
		}
		catch(InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	/** (Re)binds the Preview and ImageCapture use cases. Must run on the main thread. */
	private void bindUseCasesInternal() throws Exception {
		if( camera_provider == null )
			return;

		// unbind only our own use cases, so anything else CameraX holds is left alone
		if( preview_use_case != null ) {
			try {
				camera_provider.unbind(preview_use_case);
			}
			catch(Throwable e) {
				// ignore
			}
			preview_use_case = null;
		}
		if( image_capture != null ) {
			try {
				camera_provider.unbind(image_capture);
			}
			catch(Throwable e) {
				// ignore
			}
			image_capture = null;
		}

		Preview.Builder preview_builder = new Preview.Builder();
		if( preview_size != null ) {
			preview_builder.setTargetResolution(new android.util.Size(preview_size.width, preview_size.height));
		}
		ImageCapture.Builder capture_builder = new ImageCapture.Builder()
				.setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
				.setJpegQuality(jpeg_quality)
				.setTargetRotation(surfaceRotation());
		if( picture_size != null ) {
			capture_builder.setTargetResolution(new android.util.Size(picture_size.width, picture_size.height));
		}
		switch( flash_value ) {
			case "flash_on":
				capture_builder.setFlashMode(ImageCapture.FLASH_MODE_ON);
				break;
			case "flash_auto":
				capture_builder.setFlashMode(ImageCapture.FLASH_MODE_AUTO);
				break;
			default:
				capture_builder.setFlashMode(ImageCapture.FLASH_MODE_OFF);
				break;
		}

		applyRequestOptions(preview_builder, capture_builder);

		preview_use_case = preview_builder.build();
		image_capture = capture_builder.build();

		preview_use_case.setSurfaceProvider(ContextCompat.getMainExecutor(context), new Preview.SurfaceProvider() {
			@Override
			public void onSurfaceRequested(@NonNull SurfaceRequest request) {
				SurfaceTexture texture = preview_texture;
				if( texture != null ) {
					android.util.Size resolution = request.getResolution();
					try {
						texture.setDefaultBufferSize(resolution.getWidth(), resolution.getHeight());
					}
					catch(Throwable e) {
						// ignore
					}
					CameraControllerX.this.preview_size = new Size(resolution.getWidth(), resolution.getHeight());
					Surface surface;
					try {
						surface = new Surface(texture);
					}
					catch(Throwable e) {
						if( MyDebug.LOG )
							Log.e(TAG, "failed to wrap preview SurfaceTexture");
						request.willNotProvideSurface();
						return;
					}
					provided_surface = surface;
					request.provideSurface(surface, ContextCompat.getMainExecutor(context), new androidx.core.util.Consumer<SurfaceRequest.Result>() {
						@Override
						public void accept(SurfaceRequest.Result result) {
							// CameraX has finished with this surface
							if( provided_surface != null ) {
								try {
									provided_surface.release();
								}
								catch(Throwable e) {
									// ignore
								}
								provided_surface = null;
							}
						}
					});
				}
				else if( preview_holder != null && preview_holder.getSurface() != null && preview_holder.getSurface().isValid() ) {
					request.provideSurface(preview_holder.getSurface(), ContextCompat.getMainExecutor(context), new androidx.core.util.Consumer<SurfaceRequest.Result>() {
						@Override
						public void accept(SurfaceRequest.Result result) {
						}
					});
				}
				else {
					request.willNotProvideSurface();
				}
			}
		});

		camera = camera_provider.bindToLifecycle(ProcessLifecycleOwner.get(), camera_selector, preview_use_case, image_capture);
		first_frame_received = false;
	}

	private void rebindUseCases() {
		if( !preview_running )
			return;
		camera_executor.execute(new Runnable() {
			@Override
			public void run() {
				try {
					runOnMainSync(new Runnable() {
						@Override
						public void run() {
							try {
								bindUseCasesInternal();
							}
							catch(Throwable e) {
								if( MyDebug.LOG )
									Log.e(TAG, "failed to rebuild use cases");
								e.printStackTrace();
							}
						}
					});
				}
				catch(Throwable e) {
					// ignore
				}
			}
		});
	}

	// ------------------------------------------------------------------
	// lifecycle
	// ------------------------------------------------------------------

	@Override
	public void release() {
		if( MyDebug.LOG )
			Log.d(TAG, "release()");
		preview_running = false;
		final ProcessCameraProvider provider = camera_provider;
		if( provider != null ) {
			runOnMainSync(new Runnable() {
				@Override
				public void run() {
					try {
						provider.unbindAll();
					}
					catch(Throwable e) {
						// ignore
					}
				}
			});
		}
		camera_provider = null;
		camera = null;
		preview_use_case = null;
		image_capture = null;
		if( provided_surface != null ) {
			try {
				provided_surface.release();
			}
			catch(Throwable e) {
				// ignore
			}
			provided_surface = null;
		}
	}

	@Override
	public void unlock() {
		// not needed for CameraX
	}

	@Override
	public void reconnect() throws CameraControllerException {
		if( MyDebug.LOG )
			Log.d(TAG, "reconnect()");
		boolean was_running = preview_running;
		stopPreview();
		if( was_running )
			startPreview();
	}

	@Override
	public void setPreviewTexture(SurfaceTexture texture) {
		this.preview_texture = texture;
		this.preview_holder = null;
	}

	@Override
	public void setPreviewDisplay(SurfaceHolder holder) {
		this.preview_holder = holder;
		this.preview_texture = null;
	}

	@Override
	public void startPreview() throws CameraControllerException {
		if( MyDebug.LOG )
			Log.d(TAG, "startPreview()");
		try {
			if( camera_provider == null ) {
				ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(context);
				camera_provider = future.get(5, TimeUnit.SECONDS);
			}
			runOnMainSync(new Runnable() {
				@Override
				public void run() {
					try {
						bindUseCasesInternal();
					}
					catch(Throwable e) {
						if( MyDebug.LOG )
							Log.e(TAG, "failed to bind use cases");
						e.printStackTrace();
					}
				}
			});
			preview_running = true;
			if( camera == null ) {
				throw new CameraControllerException();
			}
			if( "flash_torch".equals(flash_value) ) {
				setTorch(true);
			}
		}
		catch(CameraControllerException e) {
			throw e;
		}
		catch(Throwable e) {
			if( MyDebug.LOG )
				Log.e(TAG, "failed to start preview");
			e.printStackTrace();
			throw new CameraControllerException();
		}
	}

	@Override
	public void stopPreview() {
		if( MyDebug.LOG )
			Log.d(TAG, "stopPreview()");
		preview_running = false;
		final ProcessCameraProvider provider = camera_provider;
		if( provider != null ) {
			runOnMainSync(new Runnable() {
				@Override
				public void run() {
					try {
						if( preview_use_case != null )
							provider.unbind(preview_use_case);
						if( image_capture != null )
							provider.unbind(image_capture);
					}
					catch(Throwable e) {
						// ignore
					}
				}
			});
		}
		preview_use_case = null;
		image_capture = null;
		camera = null;
	}

	@Override
	public boolean shouldCoverPreview() {
		return preview_running && !first_frame_received;
	}

	// ------------------------------------------------------------------
	// photo capture
	// ------------------------------------------------------------------

	private static byte[] imageProxyToJpeg(ImageProxy image) {
		ByteBuffer buffer = image.getPlanes()[0].getBuffer();
		byte[] bytes = new byte[buffer.remaining()];
		buffer.get(bytes);
		return bytes;
	}

	@Override
	public void takePicture(final PictureCallback picture, final ErrorCallback error) {
		if( MyDebug.LOG )
			Log.d(TAG, "takePicture()");
		final ImageCapture capture = image_capture;
		if( capture == null ) {
			if( error != null )
				error.onError();
			return;
		}
		picture.onStarted();

		final boolean burst = want_burst && burst_n_images > 1;
		final List<byte[]> burst_images = new ArrayList<>();
		final int n_images = burst ? burst_n_images : 1;

		camera_executor.execute(new Runnable() {
			private int taken = 0;

			private void takeNext() {
				capture.takePicture(camera_executor, new ImageCapture.OnImageCapturedCallback() {
					@Override
					public void onCaptureSuccess(@NonNull ImageProxy image) {
						byte[] jpeg;
						try {
							jpeg = imageProxyToJpeg(image);
						}
						finally {
							image.close();
						}
						taken++;
						if( burst ) {
							burst_images.add(jpeg);
							if( taken < n_images ) {
								takeNext();
							}
							else {
								picture.onBurstPictureTaken(burst_images);
								picture.onCompleted();
							}
						}
						else {
							picture.onPictureTaken(jpeg);
							picture.onCompleted();
						}
					}

					@Override
					public void onError(@NonNull ImageCaptureException exception) {
						if( MyDebug.LOG )
							Log.e(TAG, "ImageCapture failed: " + exception.getMessage());
						exception.printStackTrace();
						if( error != null )
							error.onError();
						picture.onCompleted();
					}
				});
			}

			@Override
			public void run() {
				takeNext();
			}
		});
	}

	// ------------------------------------------------------------------
	// focus / metering
	// ------------------------------------------------------------------

	private SurfaceOrientedMeteringPointFactory meteringFactory() {
		// coordinates are normalised, so a 1x1 surface gives us 0..1 inputs
		return new SurfaceOrientedMeteringPointFactory(1.0f, 1.0f);
	}

	@Override
	public boolean setFocusAndMeteringArea(List<Area> areas) {
		if( areas == null || areas.isEmpty() )
			return false;
		this.focus_areas = areas;
		this.metering_areas = areas;
		final List<Area> areas_final = areas;
		camera_executor.execute(new Runnable() {
			@Override
			public void run() {
				doFocusAndMetering(areas_final, null);
			}
		});
		return true;
	}

	private void doFocusAndMetering(List<Area> areas, final AutoFocusCallback cb) {
		final CameraControl control = getControl();
		if( control == null ) {
			if( cb != null )
				cb.onAutoFocus(false);
			return;
		}
		SurfaceOrientedMeteringPointFactory factory = meteringFactory();
		float nx = 0.5f, ny = 0.5f;
		if( areas != null && !areas.isEmpty() ) {
			Rect rect = areas.get(0).rect;
			nx = (rect.centerX() + 1000.0f) / 2000.0f;
			ny = (rect.centerY() + 1000.0f) / 2000.0f;
			nx = Math.max(0.0f, Math.min(1.0f, nx));
			ny = Math.max(0.0f, Math.min(1.0f, ny));
		}
		int flags = FocusMeteringAction.FLAG_AF | FocusMeteringAction.FLAG_AE;
		FocusMeteringAction.Builder builder = new FocusMeteringAction.Builder(factory.createPoint(nx, ny), flags);
		if( "flash_torch".equals(flash_value) ) {
			builder.disableAutoCancel();
		}
		final ListenableFuture<FocusMeteringResult> future = control.startFocusAndMetering(builder.build());
		if( cb != null ) {
			future.addListener(new Runnable() {
				@Override
				public void run() {
					boolean success = false;
					try {
						success = future.get().isFocusSuccessful();
					}
					catch(Throwable e) {
						// ignore
					}
					cb.onAutoFocus(success);
				}
			}, ContextCompat.getMainExecutor(context));
		}
	}

	@Override
	public void clearFocusAndMetering() {
		this.focus_areas = null;
		this.metering_areas = null;
		final CameraControl control = getControl();
		if( control != null ) {
			try {
				control.cancelFocusAndMetering();
			}
			catch(Throwable e) {
				// ignore
			}
		}
	}

	@Override
	public List<Area> getFocusAreas() {
		return focus_areas;
	}

	@Override
	public List<Area> getMeteringAreas() {
		return metering_areas;
	}

	@Override
	public void autoFocus(final AutoFocusCallback cb, boolean capture_follows_autofocus_hint) {
		this.capture_follows_autofocus_hint = capture_follows_autofocus_hint;
		camera_executor.execute(new Runnable() {
			@Override
			public void run() {
				doFocusAndMetering(focus_areas, cb);
			}
		});
	}

	@Override
	public void setCaptureFollowAutofocusHint(boolean capture_follows_autofocus_hint) {
		this.capture_follows_autofocus_hint = capture_follows_autofocus_hint;
	}

	@Override
	public void cancelAutoFocus() {
		final CameraControl control = getControl();
		if( control != null ) {
			try {
				control.cancelFocusAndMetering();
			}
			catch(Throwable e) {
				// ignore
			}
		}
	}

	@Override
	public void setContinuousFocusMoveCallback(ContinuousFocusMoveCallback cb) {
		this.continuous_focus_move_cb = cb;
	}

	@Override
	public boolean supportsAutoFocus() {
		int[] af_modes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
		return af_modes != null && af_modes.length > 0;
	}

	@Override
	public boolean focusIsContinuous() {
		return "continuous-picture".equals(focus_value) || "continuous-video".equals(focus_value);
	}

	@Override
	public boolean focusIsVideo() {
		return "continuous-video".equals(focus_value);
	}

	@Override
	public void setFocusValue(String focus_value) {
		int af_mode;
		if( "infinity".equals(focus_value) ) {
			af_mode = CaptureRequest.CONTROL_AF_MODE_OFF;
			focus_distance = 0.0f;
			focus_distance_set = true;
		}
		else if( "manual".equals(focus_value) ) {
			af_mode = CaptureRequest.CONTROL_AF_MODE_OFF;
			focus_distance_set = true;
		}
		else if( "macro".equals(focus_value) ) {
			af_mode = CaptureRequest.CONTROL_AF_MODE_MACRO;
			focus_distance_set = false;
		}
		else if( "fixed".equals(focus_value) ) {
			af_mode = CaptureRequest.CONTROL_AF_MODE_OFF;
			focus_distance_set = false;
		}
		else if( "continuous-video".equals(focus_value) ) {
			af_mode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO;
			focus_distance_set = false;
		}
		else if( "continuous-picture".equals(focus_value) ) {
			af_mode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE;
			focus_distance_set = false;
		}
		else {
			af_mode = CaptureRequest.CONTROL_AF_MODE_AUTO;
			focus_distance_set = false;
		}
		this.focus_value = focus_value;
		this.af_mode = af_mode;
		rebindUseCases();
	}

	private int af_mode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE;

	@Override
	public String getFocusValue() {
		return focus_value;
	}

	@Override
	public float getFocusDistance() {
		return focus_distance;
	}

	@Override
	public boolean setFocusDistance(float focus_distance) {
		this.focus_distance = focus_distance;
		this.focus_distance_set = true;
		rebindUseCases();
		return true;
	}

	// ------------------------------------------------------------------
	// flash
	// ------------------------------------------------------------------

	private void setTorch(boolean on) {
		final CameraControl control = getControl();
		if( control != null ) {
			try {
				control.enableTorch(on);
			}
			catch(Throwable e) {
				// ignore
			}
		}
	}

	@Override
	public void setFlashValue(String flash_value) {
		this.flash_value = flash_value;
		if( "flash_torch".equals(flash_value) ) {
			setTorch(true);
		}
		else {
			setTorch(false);
		}
		rebindUseCases();
	}

	@Override
	public String getFlashValue() {
		return flash_value;
	}

	@Override
	public void enableShutterSound(boolean enabled) {
		this.shutter_sound_enabled = enabled; // CameraX always plays its own; nothing to control here
	}

	// ------------------------------------------------------------------
	// exposure / iso
	// ------------------------------------------------------------------

	@Override
	public SupportedValues setSceneMode(String value) {
		this.scene_mode = value;
		return null; // not exposed through CameraX
	}

	@Override
	public String getSceneMode() {
		return scene_mode;
	}

	@Override
	public boolean sceneModeAffectsFunctionality() {
		return false;
	}

	@Override
	public SupportedValues setColorEffect(String value) {
		this.color_effect = value;
		return null;
	}

	@Override
	public String getColorEffect() {
		return color_effect;
	}

	@Override
	public SupportedValues setWhiteBalance(String value) {
		this.white_balance = value;
		if( "auto".equals(value) ) {
			this.wb_temperature = 0;
		}
		rebindUseCases();
		return null;
	}

	@Override
	public String getWhiteBalance() {
		return white_balance;
	}

	@Override
	public boolean setWhiteBalanceTemperature(int temperature) {
		if( temperature <= 0 ) {
			this.wb_temperature = 0;
		}
		else {
			this.wb_temperature = temperature;
		}
		rebindUseCases();
		return true;
	}

	@Override
	public int getWhiteBalanceTemperature() {
		return wb_temperature;
	}

	@Override
	public SupportedValues setAntiBanding(String value) {
		this.antibanding = value;
		return null;
	}

	@Override
	public String getAntiBanding() {
		return antibanding;
	}

	@Override
	public SupportedValues setISO(String value) {
		// only used when supports_iso_range is false
		return null;
	}

	@Override
	public void setManualISO(boolean manual_iso, int iso) {
		this.manual_iso = manual_iso;
		if( manual_iso ) {
			this.iso = iso;
		}
		rebindUseCases();
	}

	@Override
	public boolean isManualISO() {
		return manual_iso;
	}

	@Override
	public boolean setISO(int iso) {
		if( !manual_iso )
			return false;
		this.iso = iso;
		rebindUseCases();
		return true;
	}

	@Override
	public String getISOKey() {
		return "iso";
	}

	@Override
	public int getISO() {
		return iso;
	}

	@Override
	public long getExposureTime() {
		return exposure_time;
	}

	@Override
	public boolean setExposureTime(long exposure_time) {
		this.exposure_time = exposure_time;
		this.exposure_time_set = true;
		rebindUseCases();
		return true;
	}

	@Override
	public void setOptimiseAEForDRO(boolean optimise_ae_for_dro) {
		// not exposed through CameraX
	}

	@Override
	public void setAutoExposureLock(boolean enabled) {
		this.ae_lock = enabled;
		rebindUseCases();
	}

	@Override
	public boolean getAutoExposureLock() {
		return ae_lock;
	}

	@Override
	public int getExposureCompensation() {
		return exposure_compensation;
	}

	@Override
	public boolean setExposureCompensation(int new_exposure) {
		this.exposure_compensation = new_exposure;
		final CameraControl control = getControl();
		if( control != null ) {
			try {
				control.setExposureCompensationIndex(new_exposure);
				return true;
			}
			catch(Throwable e) {
				// ignore
			}
		}
		return false;
	}

	@Override
	public void setPreviewFpsRange(int min, int max) {
		this.preview_fps_min = min;
		this.preview_fps_max = max;
		rebindUseCases();
	}

	@Override
	public List<int[]> getSupportedPreviewFpsRange() {
		List<int[]> result = new ArrayList<>();
		try {
			Range<Integer>[] ranges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
			if( ranges != null ) {
				for(Range<Integer> range : ranges) {
					result.add(new int[]{range.getLower(), range.getUpper()});
				}
			}
		}
		catch(Throwable e) {
			// ignore
		}
		if( result.isEmpty() ) {
			result.add(new int[]{30, 30});
		}
		Collections.sort(result, new RangeSorter());
		return result;
	}

	// ------------------------------------------------------------------
	// size / zoom
	// ------------------------------------------------------------------

	@Override
	public Size getPictureSize() {
		return picture_size;
	}

	@Override
	public void setPictureSize(int width, int height) {
		this.picture_size = new Size(width, height);
		rebindUseCases();
	}

	@Override
	public Size getPreviewSize() {
		return preview_size;
	}

	@Override
	public void setPreviewSize(int width, int height) {
		this.preview_size = new Size(width, height);
		rebindUseCases();
	}

	@Override
	public int getZoom() {
		return zoom_index;
	}

	@Override
	public void setZoom(int value) {
		this.zoom_index = value;
		final CameraControl control = getControl();
		if( control != null && zoom_ratios != null && !zoom_ratios.isEmpty() ) {
			int index = Math.max(0, Math.min(zoom_ratios.size() - 1, value));
			float ratio = zoom_ratios.get(index) / 100.0f;
			try {
				control.setZoomRatio(ratio);
			}
			catch(Throwable e) {
				// ignore
			}
		}
	}

	// ------------------------------------------------------------------
	// burst / bracketing / raw / video flags
	// ------------------------------------------------------------------

	@Override
	public void setWantBurst(boolean want_burst) {
		this.want_burst = want_burst;
	}

	@Override
	public void setBurstNImages(int burst_requested_n_images) {
		this.burst_n_images = burst_requested_n_images;
	}

	@Override
	public void setBurstForNoiseReduction(boolean burst_for_noise_reduction) {
		this.burst_for_noise_reduction = burst_for_noise_reduction;
	}

	@Override
	public void setExpoBracketing(boolean want_expo_bracketing) {
		// not supported: supports_expo_bracketing is false, so the app won't request it
	}

	@Override
	public void setExpoBracketingNImages(int n_images) {
	}

	@Override
	public void setExpoBracketingStops(double stops) {
	}

	@Override
	public void setUseExpoFastBurst(boolean use_expo_fast_burst) {
	}

	@Override
	public boolean isBurstOrExpo() {
		return want_burst;
	}

	@Override
	public void setRaw(boolean want_raw, int max_raw_images) {
		// not supported: supports_raw is false
	}

	@Override
	public void setVideoHighSpeed(boolean setVideoHighSpeed) {
	}

	@Override
	public void setVideoStabilization(boolean enabled) {
		this.video_stabilization = enabled;
	}

	@Override
	public boolean getVideoStabilization() {
		return video_stabilization;
	}

	@Override
	public void setLogProfile(boolean use_log_profile, float log_profile_strength) {
		// CameraX can't attach a log profile; the GL pipeline will handle this later
	}

	@Override
	public boolean isLogProfile() {
		return false;
	}

	@Override
	public int getJpegQuality() {
		return jpeg_quality;
	}

	@Override
	public void setJpegQuality(int quality) {
		this.jpeg_quality = quality;
		rebindUseCases();
	}

	@Override
	public void setRecordingHint(boolean hint) {
		this.recording_hint = hint;
	}

	// ------------------------------------------------------------------
	// video (unsupported - Preview falls back to the Camera2 controller)
	// ------------------------------------------------------------------

	@Override
	public void initVideoRecorderPrePrepare(MediaRecorder video_recorder) {
		if( MyDebug.LOG )
			Log.e(TAG, "video recording is not supported by the CameraX controller");
	}

	@Override
	public void initVideoRecorderPostPrepare(MediaRecorder video_recorder, boolean want_photo_video_recording) throws CameraControllerException {
		throw new CameraControllerException();
	}

	// ------------------------------------------------------------------
	// misc
	// ------------------------------------------------------------------

	@Override
	public void setRotation(int rotation) {
		this.rotation = rotation;
		rebindUseCases();
	}

	@Override
	public void setLocationInfo(Location location) {
		this.location = location;
	}

	@Override
	public void removeLocationInfo() {
		this.location = null;
	}

	@Override
	public void setDisplayOrientation(int degrees) {
		this.display_orientation = degrees;
	}

	@Override
	public int getDisplayOrientation() {
		return display_orientation;
	}

	@Override
	public int getCameraOrientation() {
		Integer orientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
		return orientation != null ? orientation : 0;
	}

	@Override
	public boolean isFrontFacing() {
		Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
		return facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT;
	}

	@Override
	public boolean startFaceDetection() {
		return false; // not exposed through CameraX
	}

	@Override
	public void setFaceDetectionListener(FaceDetectionListener listener) {
		this.face_detection_listener = listener;
	}

	@Override
	public String getParametersString() {
		return null;
	}
}
