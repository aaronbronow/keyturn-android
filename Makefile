.PHONY: help check build test

help: ## Show available targets
	@grep -E '^[a-zA-Z_-]+:.*?## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*?## "}; {printf "  %-10s %s\n", $$1, $$2}'

check: ## Run Android unit tests (or report uninitialized Gradle scaffold)
	@if [ -x ./gradlew ]; then ./gradlew test; else echo "keyturn-android: Gradle project not initialized yet (skipping ./gradlew test)"; fi

build: ## Assemble debug APK
	./gradlew assembleDebug

test: ## Run unit tests
	./gradlew test
