package com.evcalex.testcard.tv

import com.evcalex.testcard.core.MemorySecretStore

/** The app under Robolectric: logins in memory, since there is no Android Keystore off a device. */
class TestApp : TestcardApp() {
    override fun createController(): AppController {
        // The app's own handler opens the crash screen; under test, say what happened.
        Thread.setDefaultUncaughtExceptionHandler { thread, error -> System.err.println("UNCAUGHT on ${thread.name}:"); error.printStackTrace() }
        return AppController(this, MemorySecretStore())
    }
}
