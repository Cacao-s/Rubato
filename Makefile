# Rubato - a rhythm game that builds its levels from your own music. Android in android/ (Kotlin), iOS in ios/ (Swift).
#
#   make setup     install the JDK, the Android SDK packages and XcodeGen
#   make run-ios   build the iOS app and launch it on its own simulator; make run is the Android device
#   make check     everything CI gates on, both platforms; run before push or tag
#
# Windows has no make: make.ps1 carries the Android targets.
# ios/Rubato.xcodeproj is generated from ios/project.yml and not committed.

SHELL        := /bin/bash
VERSION      ?=
ANDROID_HOME ?= /opt/homebrew/share/android-commandlinetools
export ANDROID_HOME

RUN          := mise exec --
GRADLE       := cd android && $(RUN) ./gradlew --console=plain
APP_GRADLE   := android/app/build.gradle.kts
APP_VERSION   = $(shell sed -n 's/^ *versionName = "\(.*\)"/\1/p' $(APP_GRADLE))
COMPILE_SDK   = $(shell sed -n 's/^ *compileSdk = //p' $(APP_GRADLE))
BUILD_TOOLS   = $(shell sed -n 's/^ *buildToolsVersion = "\(.*\)"/\1/p' $(APP_GRADLE))

IOS_BUILD    := ios/build
IOS_ARCHIVE  := $(IOS_BUILD)/Rubato.xcarchive
IOS_EXPORT   := $(IOS_BUILD)/export
BUNDLE_ID    := com.zeyanlin.rubato
SIMULATOR    ?= Rubato iPhone
XCODEBUILD   := xcodebuild -project ios/Rubato.xcodeproj -scheme Rubato

.DEFAULT_GOAL := help
.PHONY: help setup generate icon build run test test-device build-ios run-ios test-ios open check check-android check-ios clean release release-ios archive ipa _release-ready

help: ## Show this help
	@awk 'BEGIN {FS = ":.*## "} /^[a-z][a-z0-9-]*:.*## / {printf "  \033[36m%-14s\033[0m %s\n", $$1, $$2}' $(MAKEFILE_LIST)

setup: ## Install the JDK, the Android SDK packages and XcodeGen
	mise install
	$(RUN) sdkmanager --sdk_root="$(ANDROID_HOME)" "platforms;android-$(COMPILE_SDK)" "build-tools;$(BUILD_TOOLS)"

generate: ## Regenerate the string tables from shared/i18n and the Xcode project
	python3 -I tools/codegen/i18n.py
	cd ios && $(RUN) xcodegen generate --quiet

icon: ## Render the iOS app icon from tools/icon/app-icon.svg (needs rsvg-convert and ImageMagick)
	rsvg-convert -w 1024 -h 1024 tools/icon/app-icon.svg | magick - -alpha off -type TrueColor \
		ios/Rubato/Resources/Assets.xcassets/AppIcon.appiconset/AppIcon.png

build: ## Android debug APK
	$(GRADLE) :app:assembleDebug

run: ## Install the Android debug build on the connected device and launch it
	$(GRADLE) :app:installDebug
	adb shell am start -W -n com.ruru.rubato/.MainActivity

test: ## Android unit tests
	$(GRADLE) :core:test :app:testDebugUnitTest

test-device: ## Instrumented tests on the connected device, as a side-by-side .perf app
	$(GRADLE) --init-script ../tools/android/side-by-side.init.gradle :app:connectedDebugAndroidTest

build-ios: generate ## iOS app for the simulator
	$(XCODEBUILD) -destination 'generic/platform=iOS Simulator' -derivedDataPath $(IOS_BUILD) build

run-ios: build-ios ## Launch the iOS app on SIMULATOR
	xcrun simctl boot '$(SIMULATOR)' 2>/dev/null || true
	open -a Simulator
	xcrun simctl install '$(SIMULATOR)' $(IOS_BUILD)/Build/Products/Debug-iphonesimulator/Rubato.app
	xcrun simctl launch '$(SIMULATOR)' $(BUNDLE_ID)

test-ios: ## Unit tests of every Swift package (no simulator)
	bash tools/ci/ios.sh test

open: generate ## Open the iOS project in Xcode
	open ios/Rubato.xcodeproj

check: check-android check-ios ## Everything CI gates on, both platforms

check-android: ## Translations, unit tests, debug and release builds, no INTERNET permission
	$(RUN) bash tools/ci/android.sh

check-ios: ## Translations, Swift package tests, simulator build
	$(RUN) bash tools/ci/ios.sh

clean: ## Remove build output
	$(GRADLE) clean
	rm -rf $(IOS_BUILD) ios/Packages/*/.build

release: _release-ready check-android ## Signed AAB for Google Play; needs VERSION=x.y.z
	$(GRADLE) :app:bundleRelease
	@echo "Built android/app/build/outputs/bundle/release/app-release.aab"

release-ios: check-ios archive ipa ## Signed IPA for the App Store in ios/build/export

archive: generate ## Archive the iOS Release build (automatic signing)
	$(XCODEBUILD) -configuration Release -destination 'generic/platform=iOS' -archivePath $(IOS_ARCHIVE) \
		-derivedDataPath $(IOS_BUILD) -allowProvisioningUpdates archive

ipa: ## Export the IPA from the archive
	PATH="/usr/bin:/bin:/usr/sbin:/sbin:$$PATH" xcodebuild -exportArchive -archivePath $(IOS_ARCHIVE) \
		-exportOptionsPlist ios/exportOptions.plist -exportPath $(IOS_EXPORT) -allowProvisioningUpdates

_release-ready:
	@test -n "$(VERSION)" || { echo "VERSION is required: make release VERSION=x.y.z" >&2; exit 2; }
	@test "$(VERSION)" = "$(APP_VERSION)" || { echo "versionName is $(APP_VERSION), not $(VERSION)" >&2; exit 1; }
	@test -f android/keystore.properties || { echo "android/keystore.properties is missing; the AAB would be debug-signed" >&2; exit 1; }
