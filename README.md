# OpenStudio

Native Android handset app. It screens your own incoming calls on the phone that holds the SIM. The local PBX, Shizuku audio bridge, SIP engine, and voice pipeline are Android modules. There is no browser UI and no second outbound cellular call.

## Install

The debug APK is attached to the latest GitHub release:

https://github.com/onnxscibroccoli/openstudio/releases/latest

On the phone: allow installs from the browser, install the APK, then follow [PROVISIONING.md](PROVISIONING.md).

You need Android 8 or newer, a physical SIM, Shizuku, and both the call-screening role and the phone-app role.

## Build

Open this folder in Android Studio (AGP 8.7, JDK 17) or:

```
export ANDROID_HOME="$HOME/Android/Sdk"
gradle assembleDebug
```

The native library `libopenstudio.so` is built with the NDK (CMake 3.22, C++17).
