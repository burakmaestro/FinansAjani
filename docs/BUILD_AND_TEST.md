# Android build and test

## Requirements
- JDK 21
- Android SDK with the compile SDK required by `app/build.gradle.kts`
- Gradle 9.3.1

The repository currently contains `gradle-wrapper.properties` but does not contain `gradle-wrapper.jar`. Until the wrapper is regenerated and committed, use an installed Gradle 9.3.1 distribution.

## Verification
Run from the repository root:

```bash
gradle --no-daemon testDebugUnitTest
gradle --no-daemon assembleDebug
```

Run both together after targeted tests pass:

```bash
gradle --no-daemon testDebugUnitTest assembleDebug
```

Do not use release signing credentials for debug verification. Never commit `.env`, local.properties, keystores, or debug signing files.
