package com.example

import org.junit.runners.model.FrameworkMethod
import org.robolectric.RobolectricTestRunner
import org.robolectric.internal.bytecode.InstrumentationConfiguration

/** Keep the JVM SFTP filesystem SPI and its security registrars in the same classloader. */
class SshAwareRobolectricTestRunner(testClass: Class<*>) : RobolectricTestRunner(testClass) {
    override fun createClassLoaderConfig(method: FrameworkMethod): InstrumentationConfiguration =
        InstrumentationConfiguration.Builder(super.createClassLoaderConfig(method))
            .doNotAcquirePackage("org.apache.sshd.")
            // MINA keeps the first Ed25519 provider it finds for the whole JVM. Every runner that can
            // load MINA must exclude it too, or later servers silently refuse Ed25519 keys.
            .doNotAcquirePackage("net.i2p.crypto.")
            .build()
}
