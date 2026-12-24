package com.example

import org.junit.runners.model.FrameworkMethod
import org.robolectric.RobolectricTestRunner
import org.robolectric.internal.bytecode.InstrumentationConfiguration

/** Keep the JVM SFTP filesystem SPI and its security registrars in the same classloader. */
class SshAwareRobolectricTestRunner(testClass: Class<*>) : RobolectricTestRunner(testClass) {
    override fun createClassLoaderConfig(method: FrameworkMethod): InstrumentationConfiguration =
        InstrumentationConfiguration.Builder(super.createClassLoaderConfig(method))
            .doNotAcquirePackage("org.apache.sshd.")
            // The server's Ed25519 provider must come from the same loader as the server.
            .doNotAcquirePackage("net.i2p.crypto.")
            .build()
}
