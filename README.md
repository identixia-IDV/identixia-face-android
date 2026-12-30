# Identixia FaceSDK for Android

Android SDK for on-device face recognition, liveness detection, and biometric verification with Java and Kotlin integration.

<!-- identixia-sample-links -->
See the [Identixia Face SDK sample apps](https://github.com/identixia-IDV/identixia-face-samples) for platform examples and [release downloads](https://github.com/identixia-IDV/identixia-face-samples/releases).

On-device face recognition, face detection, and liveness detection.

## Install

`settings.gradle`:

```groovy
maven {
    url "https://maven.pkg.github.com/identixia-IDV/identixia-face-android"
    credentials { username = "<github user>"; password = "<token with read:packages>" }
}
```

```groovy
implementation "com.identixia:face-ui:2.0.4"
```

`face-ui` brings `com.identixia:face-kit` and `com.identixia:face-sdk-core`.

## Models, license, and grant

The Maven packages do not contain models. Download the edition you licensed from Identixia, or from:

```
https://downloads.identixia.com/facesdk/2.0.4/models/
```

Ship `catalog.ixm` with the model files your type needs, plus `license.txt` and `grant.json`. Point `config.yaml` `models.path` at that folder.

| Type | Models |
|---|---|
| Full | 20 mobile models, 39.7 MB |
| Liveness | 15 mobile models, 24.0 MB |
| Recognition | 16 mobile models, 25.7 MB |

A license key is required to open the models.
