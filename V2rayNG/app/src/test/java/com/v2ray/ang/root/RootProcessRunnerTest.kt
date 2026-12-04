package com.v2ray.ang.root

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.TimeUnit

class RootProcessRunnerTest {
    private fun command(mode: String): List<String> {
        val executable = if (System.getProperty("os.name").startsWith("Windows")) "java.exe" else "java"
        val java = File(File(System.getProperty("java.home"), "bin"), executable).absolutePath
        val fixture = RootProcessFixture::class.java
        val classPath = File(fixture.protectionDomain.codeSource.location.toURI()).absolutePath
        return listOf(java, "-cp", classPath, fixture.name, mode)
    }

    @Test fun `a silent blocked command respects its deadline`() {
        val start = System.nanoTime()
        val result = RootProcessRunner.run(command("silent"), 500)
        assertEquals(-1, result.code)
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 3000)
    }
    @Test fun `inherited stdout cannot hold a completed command open`() {
        val start = System.nanoTime()
        val result = RootProcessRunner.run(command("inherited"), 5000)
        assertEquals(0, result.code)
        assertTrue(result.output.contains("complete"))
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 5000)
    }
    @Test fun `large output is drained without unbounded retention`() {
        val result = RootProcessRunner.run(command("large"), 10000, 4096)
        assertEquals(0, result.code)
        assertEquals(4096, result.output.length)
    }
    @Test fun `failure status and diagnostic output survive`() {
        val result = RootProcessRunner.run(command("failure"), 5000)
        assertEquals(4, result.code)
        assertTrue(result.output.contains("lock-unavailable"))
    }
}
