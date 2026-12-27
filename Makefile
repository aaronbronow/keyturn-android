JAVA_HOME ?= $(shell if [ -d "$(HOME)/.local/jdk-17" ]; then echo "$(HOME)/.local/jdk-17"; elif [ -d "/home/aaron/Android/jdk/jdk-21.0.13+9" ]; then echo "/home/aaron/Android/jdk/jdk-21.0.13+9"; fi)
ANDROID_SERIAL ?= 100.94.13.122:5555
ADB ?= $(HOME)/Android/Sdk/platform-tools/adb

.PHONY: help check build test e2e deploy-emu deploy-device

help: ## Show available targets
	@grep -E '^[a-zA-Z_-]+:.*?## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*?## "}; {printf "  %-14s %s\n", $$1, $$2}'

check: ## Run Android unit tests
	JAVA_HOME=$(JAVA_HOME) ./gradlew testDebugUnitTest

build: ## Assemble debug APK
	JAVA_HOME=$(JAVA_HOME) ./gradlew assembleDebug

test: ## Run unit tests
	JAVA_HOME=$(JAVA_HOME) ./gradlew testDebugUnitTest

e2e: ## Run instrumented E2E tests on an ephemeral headless emulator (or USE_LOCAL_DEVICE=1)
	./scripts/e2e-remote.sh

deploy-emu: build ## Install and launch debug APK on surf-ai emulator, then disconnect adb
	$(ADB) connect $(ANDROID_SERIAL)
	$(ADB) -s $(ANDROID_SERIAL) install -r app/build/outputs/apk/debug/app-debug.apk
	$(ADB) -s $(ANDROID_SERIAL) shell am start -n com.packablock.keyturn.debug/com.packablock.keyturn.ui.MainActivity
	$(ADB) disconnect $(ANDROID_SERIAL)

deploy-device: build ## Install and launch debug APK on SERIAL (defaults to ANDROID_SERIAL)
	$(eval TARGET := $(if $(SERIAL),$(SERIAL),$(ANDROID_SERIAL)))
	$(ADB) connect $(TARGET) || true
	$(ADB) -s $(TARGET) install -r app/build/outputs/apk/debug/app-debug.apk
	$(ADB) -s $(TARGET) shell am start -n com.packablock.keyturn.debug/com.packablock.keyturn.ui.MainActivity
