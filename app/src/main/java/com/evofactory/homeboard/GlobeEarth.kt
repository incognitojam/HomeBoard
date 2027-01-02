package com.evofactory.homeboard

import android.content.res.Resources
import android.graphics.*
import androidx.core.graphics.withSave
import kotlin.math.*
import kotlin.random.Random

internal class GlobeTextures(private val resources: Resources) {
    private fun decode(id: Int, repeat: Boolean): BitmapShader {
        val bitmap = BitmapFactory.decodeResource(resources, id, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
        })
        bitmap.setHasMipMap(true)
        return BitmapShader(bitmap, if (repeat) Shader.TileMode.REPEAT else Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }
    val earth = decode(R.drawable.globe_earth, true)
    val britain = decode(R.drawable.globe_britain, false)
}

internal class GlobeProjection(val view: GlobeView) {
    private val tilt = Math.toRadians(view.centre)
    private val up = sin(tilt)
    private val front = cos(tilt)
    var x = 0f
    var y = 0f
    var depth = 0f

    // Orthographic projection shared by the mesh and all its pins.
    fun project(lat: Double, lon: Double) {
        val phi = Math.toRadians(lat)
        val lambda = Math.toRadians(lon - view.lon)
        val north = sin(phi)
        val along = cos(phi) * cos(lambda)
        depth = (front * along + up * north).toFloat()
        x = (427 + view.radius * cos(phi) * sin(lambda)).toFloat()
        y = (240 + view.drop - view.radius * (front * north - up * along)).toFloat()
    }
}

internal class GlobeEarth {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val stars = Bitmap.createBitmap(854, 480, Bitmap.Config.ARGB_8888).apply {
        val c = Canvas(this)
        c.drawColor(Color.BLACK)
        val rng = Random(712)
        val colors = longArrayOf(0xffe6ddc8, 0xffbedcff, 0xffffc3b1)
        repeat(490) {
            val x = rng.nextFloat() * width
            val y = rng.nextFloat() * height
            val intensity = rng.nextFloat().pow(3)
            val size = .6f + 1.35f * intensity
            paint.fill(colors.random(rng)).alpha = (45 * intensity).toInt()
            c.drawCircle(x, y, size * 2f, paint)
            paint.alpha = (48 + 132 * intensity).toInt()
            c.drawCircle(x, y, size * .7f, paint)
        }
    }
    private val halo = RadialGradient(0f, 0f, 263f,
        intArrayOf(0xff082566.toInt(), 0xff0732b5.toInt(), 0xa4002599.toInt(), 0x000018ae),
        floatArrayOf(0f, .85f, .89f, 1f), Shader.TileMode.CLAMP)
    private val light = RadialGradient(-60f, -53f, 285f,
        intArrayOf(0x66d3d3ff, 0x0fbbbbff, 0, 0x65000023),
        floatArrayOf(0f, .39f, .60f, 1f), Shader.TileMode.CLAMP)
    private val edge = RadialGradient(0f, 0f, 224f,
        intArrayOf(0, 0, 0x3f0064ff), floatArrayOf(0f, .958f, 1f), Shader.TileMode.CLAMP)
    private val vertices = FloatArray(81 * 41 * 2)
    private val coords = FloatArray(vertices.size)
    private val depth = FloatArray(vertices.size / 2)
    private val faces = ShortArray(80 * 40 * 6)
    private val surface = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(surface).apply { scale(640f / WIDTH, 1f) }
    private val dst = RectF(0f, 0f, WIDTH, HEIGHT)
    private var previous: GlobeView? = null

    fun draw(c: Canvas, p: GlobeProjection, textures: GlobeTextures?) {
        if (p.view != previous) {
            val radius = p.view.radius.toFloat()
            if (radius < 600f) {
                canvas.drawBitmap(stars, null, dst, paint.fill(0xffffffff))
                canvas.withSave {
                    translate(427f, 240f + p.view.drop.toFloat())
                    scale(radius / 224f, radius / 224f)
                    drawCircle(0f, 0f, 263f, paint.shade(halo))
                }
            }
            canvas.drawCircle(427f, 240f + p.view.drop.toFloat(), radius, paint.fill(0xff252677))
            if (textures != null) {
                mesh(p, textures.earth, false)
                if (radius > 1200f) mesh(p, textures.britain, true)
            }
            if (radius < 900f) canvas.withSave {
                translate(427f, 240f + p.view.drop.toFloat())
                scale(radius / 224f, radius / 224f)
                drawCircle(0f, 0f, 224f, paint.shade(light).apply {
                    alpha = (255f * ((900f - radius) / 600f).coerceIn(0f, 1f)).toInt()
                })
                drawCircle(0f, 0f, 224f, paint.shade(edge))
            }
            previous = p.view.takeIf { textures != null }
        }
        c.drawBitmap(surface, null, dst, paint.fill(0xffffffff))
    }

    // Tessellate only the spherical cap in view. Continuous U coordinates across
    // the dateline let the repeating shader interpolate through 180° correctly.
    private fun mesh(p: GlobeProjection, texture: Shader, region: Boolean) {
        val view = p.view
        val reach = hypot(427.0, 240.0 + view.drop)
        val cap = Math.toDegrees(asin(min(1.0, reach / view.radius)))
        val halfWidth = if (abs(view.centre) + cap >= 90) 180.0 else
            Math.toDegrees(asin(sin(Math.toRadians(cap)) / cos(Math.toRadians(view.centre))))
        val centre = (view.lon + 180.0).mod(360.0) - 180.0
        val west = if (region) max(centre - halfWidth, -11.0) else centre - halfWidth
        val east = if (region) min(centre + halfWidth, 5.0) else centre + halfWidth
        val north = min(view.centre + cap, if (region) 61.0 else 90.0)
        val south = max(view.centre - cap, if (region) 49.0 else -90.0)
        if (west >= east || south >= north) return
        if (!region && west >= -11 && east <= 5 && north <= 61 && south >= 49) return
        // Close to the surface the same screen area is nearly flat. Keep the
        // curvature error small without redrawing thousands of tiny triangles.
        val step = Math.toDegrees(sqrt(2.0 / view.radius))
        val columns = ceil((east - west) / step).toInt().coerceIn(2, 80)
        val rows = ceil((north - south) / step).toInt().coerceIn(2, 40)
        var n = 0
        var count = 0
        for (j in 0..rows) {
            val lat = north + (south - north) * j / rows
            for (i in 0..columns) {
                val lon = west + (east - west) * i / columns
                p.project(lat, lon)
                vertices[2 * n] = p.x
                vertices[2 * n + 1] = p.y
                depth[n] = p.depth
                coords[2 * n] = (if (region) (lon + 11) * 128 else (lon + 180) * 4096 / 360).toFloat()
                coords[2 * n + 1] = (if (region) (61 - lat) * 128 else (90 - lat) * 2048 / 180).toFloat()
                val a = n - columns - 2
                if (i > 0 && j > 0 && depth[n] + depth[a] > 0) {
                    faces[count++] = a.toShort()
                    faces[count++] = (a + 1).toShort()
                    faces[count++] = n.toShort()
                    faces[count++] = a.toShort()
                    faces[count++] = n.toShort()
                    faces[count++] = (n - 1).toShort()
                }
                n++
            }
        }
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, n * 2, vertices, 0, coords, 0, null, 0,
            faces, 0, count, paint.shade(texture))
        paint.shader = null
    }
}
