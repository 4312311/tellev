package app.tellev.core.wechat.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 郊区山林带（2026-12-27）：地形噪声的值域 / 确定性 / 种子差异 / 两档覆盖。
 * 噪声驱动 drawOutskirts 的大片绿坡与山脊三角，不依赖 AI 给地貌。
 */
class WxMapOutskirtsTest {

    @Test
    fun `terrain noise stays in 0_1 and is deterministic per seed`() {
        for (seed in intArrayOf(0, 1, 12345, -7)) {
            var x = -0.35f
            while (x <= 1.35f + 1e-6f) {
                var y = -0.35f
                while (y <= 1.35f + 1e-6f) {
                    val n = wxMapTerrainNoise(x, y, seed)
                    assertTrue("noise=$n at ($x,$y) seed=$seed", n in 0f..1f)
                    assertEquals(n, wxMapTerrainNoise(x, y, seed), 1e-6f)
                    y += 0.17f
                }
                x += 0.13f
            }
        }
    }

    @Test
    fun `terrain noise differs across seeds and both backdrop bands are reachable`() {
        // 种子相位真的挪了（同一点不同种子出过不同值）；丘 / 山两档都有格子命中，
        // 否则山林带在实装阈值下画不出来。
        val seeds = intArrayOf(101, 202, 303)
        val first = wxMapTerrainNoise(0.2f, 0.3f, seeds[0])
        assertTrue(seeds.any { wxMapTerrainNoise(0.2f, 0.3f, it) != first })
        val sampled = IntArray(3)
        for (seed in seeds) {
            var x = -0.3f
            while (x <= 1.3f) {
                var y = -0.3f
                while (y <= 1.3f) {
                    val n = wxMapTerrainNoise(x, y, seed)
                    when {
                        n >= WX_MAP_BACKDROP_MOUNTAIN -> sampled[2]++
                        n >= WX_MAP_BACKDROP_HILL -> sampled[1]++
                        else -> sampled[0]++
                    }
                    y += 0.1f
                }
                x += 0.1f
            }
        }
        assertTrue("山档一格都没有：${sampled.toList()}", sampled[2] > 0)
        assertTrue("丘档一格都没有：${sampled.toList()}", sampled[1] > 0)
    }

    @Test
    fun `backdrop thresholds stay ordered`() {
        assertTrue(WX_MAP_BACKDROP_HILL < WX_MAP_BACKDROP_MOUNTAIN)
    }
}
