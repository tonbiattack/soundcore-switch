package com.tonbiattack.soundcoreswitch.desktop.platform

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** 排他制御のテスト。 */
class SwitchLockTest {

    private fun tempLockFile() = Files.createTempDirectory("soundcore-lock").resolve("switch.lock").toFile()

    @Test
    fun `同じファイルのロックは重ねて取れない`() = runBlocking {
        val file = tempLockFile()
        val first = SwitchLock(file)
        val second = SwitchLock(file)

        val nested = first.withExclusive {
            second.withExclusive { "second" }
        }

        assertEquals(LockResult.Busy, (nested as LockResult.Acquired).value)
    }

    @Test
    fun `同じインスタンスの入れ子も待たずに失敗する`() = runBlocking {
        val lock = SwitchLock(tempLockFile())

        val nested = lock.withExclusive {
            lock.withExclusive { "inner" }
        }

        assertEquals(LockResult.Busy, (nested as LockResult.Acquired).value)
    }

    @Test
    fun `解放後は取得できる`() = runBlocking {
        val file = tempLockFile()
        val first = SwitchLock(file)
        val second = SwitchLock(file)

        val acquired = first.withExclusive { "first" }
        assertTrue(acquired is LockResult.Acquired)

        val after = second.withExclusive { "second" }
        assertEquals("second", (after as LockResult.Acquired).value)
    }

    @Test
    fun `待機を指定しても保持中は Busy で返る`() = runBlocking {
        val lock = SwitchLock(tempLockFile())

        val result = lock.withExclusive {
            lock.withExclusive(timeoutMillis = 150) { "inner" }
        }

        assertEquals(LockResult.Busy, (result as LockResult.Acquired).value)
    }

    @Test
    fun `ブロックが例外でもロックは解放される`() = runBlocking {
        val file = tempLockFile()
        val lock = SwitchLock(file)

        runCatching {
            lock.withExclusive { error("失敗") }
        }

        val after = lock.withExclusive { "ok" }
        assertEquals("ok", (after as LockResult.Acquired).value)
    }
}
