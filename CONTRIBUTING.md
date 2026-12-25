# Contributing to Thumbless

Bug reports, ideas and pull requests are all welcome.

**Reporting a bug:** say what you asked for, what it did instead, and your phone, Android version and model. Please check
screenshots and logs for private messages before you post them.

**Sending a change:**

1. For anything large, open an issue first so we can agree on the approach.
2. Fork the repository, make your change, and keep the pull request to one thing.
3. Run `./gradlew :app:testDebugUnitTest :app:lintDebug`.
4. Say what you tested, and on which phone or emulator. Take extra care with `Safety.kt` and anything that sends.

The code is available to read and improve here, but not to reuse elsewhere. By contributing, you agree to section 4 of the
[licence](LICENSE): you keep the copyright in your work and let Thumbless use it.
