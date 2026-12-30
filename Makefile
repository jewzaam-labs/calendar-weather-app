# Needs JAVA_HOME pointing at a JDK 17 and the Android SDK location in local.properties (sdk.dir) or ANDROID_HOME.
# On Windows make runs recipes through cmd, which may not look in the current directory, so use the full path.
GRADLE ?= $(if $(filter Windows_NT,$(OS)),$(subst /,\,$(CURDIR))\gradlew.bat,./gradlew) --console=plain

.PHONY: check test apk
check:
	$(GRADLE) :core:test :app:lintDebug :app:assembleDebug

test:
	$(GRADLE) :core:test

apk:
	$(GRADLE) :app:assembleDebug
