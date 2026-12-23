JAVA_HOME ?= $(shell if [ -d "$(HOME)/.local/jdk-17" ]; then echo "$(HOME)/.local/jdk-17"; elif [ -d "/home/aaron/Android/jdk/jdk-21.0.13+9" ]; then echo "/home/aaron/Android/jdk/jdk-21.0.13+9"; fi)
ANDROID_SERIAL ?= 100.94.13.122:5555
ADB ?= $(HOME)/Android/Sdk/platform-tools/adb

.PHONY: help check build test e2e

help: ## Show available targets
	@grep -E '^[a-zA-Z_-]+:.*?## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*?## "}; {printf "  %-10s %s\n", $$1, $$2}'

check: ## Run Android unit tests
	JAVA_HOME=$(JAVA_HOME) ./gradlew testDebugUnitTest

build: ## Assemble debug APK
	JAVA_HOME=$(JAVA_HOME) ./gradlew assembleDebug

test: ## Run unit tests
	JAVA_HOME=$(JAVA_HOME) ./gradlew testDebugUnitTest

e2e: ## Run instrumented E2E tests on an ephemeral headless emulator (or USE_LOCAL_DEVICE=1)
	./scripts/e2e-remote.sh
