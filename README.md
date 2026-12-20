# PickCam

Simple camera app (Kotlin + CameraX).

- Open from launcher: take photo, record video, or pick from gallery. The result is shown on screen.
- When another app asks for the camera through the standard camera intent
  (IMAGE_CAPTURE / VIDEO_CAPTURE, e.g. Chrome's file upload "Camera" option),
  PickCam opens and returns the photo/video you capture OR pick from the gallery.

Note: apps that use their own built-in camera (WhatsApp camera, video calls) do not use
this intent, so they will not open PickCam.

## Build
1. Install Android Studio.
2. File > Open > select this PickCam folder. Let Gradle sync finish (needs internet).
3. Plug in your phone (USB debugging on) and press Run, or use
   Build > Build Bundle(s) / APK(s) > Build APK(s). The APK is in app/build/outputs/apk/debug/.
4. Install the APK. Then, when an app asks which camera to use, choose PickCam.
