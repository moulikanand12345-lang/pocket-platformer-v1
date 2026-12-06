package com.example.platformer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The whole game: input, physics, rendering. World units are tiles;
 * the screen shows ROWS_VISIBLE tiles vertically and scales to fit.
 */
class GameView(context: Context) : SurfaceView(context), SurfaceHolder.Callback, Runnable {

    private enum class State { MENU, PLAYING, LEVEL_DONE, GAME_OVER, WON }

    private class Body(var x: Float, var y: Float, val w: Float, val h: Float) {
        var vx = 0f
        var vy = 0f
        var onGround = false
    }

    private class Enemy(val body: Body, var dir: Int) {
        var alive = true
    }

    private companion object {
        const val ROWS_VISIBLE = 11f
        const val STEP = 1f / 60f
        const val GRAVITY = 38f
        const val MOVE_SPEED = 6.5f
        const val JUMP_V = -15.5f
        const val MAX_FALL = 22f
        const val ENEMY_SPEED = 2f
    }

    // ---- game state -------------------------------------------------------
    private val prefs = context.getSharedPreferences("platformer", Context.MODE_PRIVATE)
    private var state = State.MENU
    private var levelIndex = 0
    private var grid: Array<CharArray> = emptyArray()
    private var cols = 0
    private var rows = 0
    private val player = Body(1f, 8f, 0.7f, 0.9f)
    private val enemies = ArrayList<Enemy>()
    private var score = 0
    private var best = prefs.getInt("best", 0)
    private var lives = 3
    private var invuln = 0f
    private var facing = 1
    private var coyote = 0f
    private var jumpConsumed = false
    private var time = 0f
    private var camX = 0f
    private var scale = 1f

    // ---- input (written by UI thread, read by game thread) ----------------
    @Volatile private var leftHeld = false
    @Volatile private var rightHeld = false
    @Volatile private var jumpHeld = false
    @Volatile private var tapPending = false
    private val leftBtn = RectF()
    private val rightBtn = RectF()
    private val jumpBtn = RectF()

    // ---- drawing helpers ---------------------------------------------------
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()
    private val sky = Color.rgb(135, 206, 235)
    private val dirt = Color.rgb(121, 85, 72)
    private val grass = Color.rgb(76, 175, 80)
    private val gold = Color.rgb(255, 202, 40)

    private var thread: Thread? = null
    @Volatile private var running = false

    init {
        holder.addCallback(this)
        loadLevel(0)
    }

    // ---- level handling ----------------------------------------------------
    private fun loadLevel(i: Int) {
        val src = Levels.all[i]
        rows = src.size
        cols = src.maxOf { it.length }
        grid = Array(rows) { r -> CharArray(cols) { c -> src[r].getOrElse(c) { '.' } } }
        enemies.clear()
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (grid[r][c] == 'E') {
                    enemies.add(Enemy(Body(c + 0.1f, r + 0.2f, 0.8f, 0.8f), -1))
                    grid[r][c] = '.'
                }
            }
        }
        resetPlayer()
    }

    private fun resetPlayer() {
        player.x = 1f
        player.y = 8f
        player.vx = 0f
        player.vy = 0f
        invuln = 1.5f
    }

    private fun startGame() {
        score = 0
        lives = 3
        levelIndex = 0
        loadLevel(0)
        state = State.PLAYING
    }

    private fun saveBest() {
        if (score > best) {
            best = score
            prefs.edit().putInt("best", best).apply()
        }
    }

    private fun handleTap() {
        when (state) {
            State.MENU -> startGame()
            State.LEVEL_DONE -> {
                levelIndex++
                loadLevel(levelIndex)
                state = State.PLAYING
            }
            State.GAME_OVER, State.WON -> state = State.MENU
            State.PLAYING -> {}
        }
    }

    private fun levelComplete() {
        score += 200
        saveBest()
        state = if (levelIndex + 1 < Levels.all.size) State.LEVEL_DONE else State.WON
    }

    private fun loseLife() {
        lives--
        if (lives <= 0) {
            saveBest()
            state = State.GAME_OVER
        } else {
            resetPlayer()
        }
    }

    private fun hurt() {
        if (invuln > 0f) return
        loseLife()
    }

    // ---- physics -----------------------------------------------------------
    private fun solid(tx: Int, ty: Int): Boolean {
        if (tx < 0 || tx >= cols) return true
        if (ty < 0 || ty >= rows) return false
        return grid[ty][tx] == '#'
    }

    private fun moveX(b: Body, dx: Float): Boolean {
        b.x += dx
        val top = floor(b.y + 0.001f).toInt()
        val bottom = floor(b.y + b.h - 0.001f).toInt()
        if (dx > 0f) {
            val tx = floor(b.x + b.w).toInt()
            for (ty in top..bottom) {
                if (solid(tx, ty)) {
                    b.x = tx - b.w - 0.001f
                    return true
                }
            }
        } else if (dx < 0f) {
            val tx = floor(b.x).toInt()
            for (ty in top..bottom) {
                if (solid(tx, ty)) {
                    b.x = tx + 1f + 0.001f
                    return true
                }
            }
        }
        return false
    }

    private fun moveY(b: Body, dy: Float) {
        b.y += dy
        b.onGround = false
        val left = floor(b.x + 0.001f).toInt()
        val right = floor(b.x + b.w - 0.001f).toInt()
        if (dy > 0f) {
            val ty = floor(b.y + b.h).toInt()
            for (tx in left..right) {
                if (solid(tx, ty)) {
                    b.y = ty - b.h - 0.001f
                    b.vy = 0f
                    b.onGround = true
                    return
                }
            }
        } else if (dy < 0f) {
            val ty = floor(b.y).toInt()
            for (tx in left..right) {
                if (solid(tx, ty)) {
                    b.y = ty + 1f + 0.001f
                    b.vy = 0f
                    return
                }
            }
        }
    }

    private fun overlaps(a: Body, b: Body): Boolean =
        a.x < b.x + b.w && a.x + a.w > b.x && a.y < b.y + b.h && a.y + a.h > b.y

    private fun update(dt: Float) {
        time += dt
        if (tapPending) {
            tapPending = false
            handleTap()
        }
        if (state != State.PLAYING) return
        if (invuln > 0f) invuln -= dt

        // input -> velocity
        val dir = (if (rightHeld) 1 else 0) - (if (leftHeld) 1 else 0)
        player.vx = dir * MOVE_SPEED
        if (dir != 0) facing = dir

        // jumping: coyote time + variable height
        if (player.onGround) coyote = 0.1f else coyote -= dt
        if (!jumpHeld) jumpConsumed = false
        if (jumpHeld && !jumpConsumed && coyote > 0f) {
            player.vy = JUMP_V
            player.onGround = false
            coyote = 0f
            jumpConsumed = true
        }
        if (!jumpHeld && player.vy < JUMP_V * 0.4f) player.vy = JUMP_V * 0.4f

        player.vy = min(player.vy + GRAVITY * dt, MAX_FALL)
        moveX(player, player.vx * dt)
        moveY(player, player.vy * dt)

        if (player.y > rows + 1f) {
            loseLife()
            return
        }

        // tiles touched by the player
        val x0 = floor(player.x).toInt()
        val x1 = floor(player.x + player.w).toInt()
        val y0 = floor(player.y).toInt()
        val y1 = floor(player.y + player.h).toInt()
        for (ty in y0..y1) {
            for (tx in x0..x1) {
                if (tx < 0 || tx >= cols || ty < 0 || ty >= rows) continue
                when (grid[ty][tx]) {
                    'o' -> {
                        grid[ty][tx] = '.'
                        score += 10
                    }
                    '^' -> if (invuln <= 0f && player.y + player.h > ty + 0.55f) {
                        loseLife()
                        return
                    }
                    'F' -> {
                        levelComplete()
                        return
                    }
                }
            }
        }

        // enemies
        for (e in enemies) {
            if (!e.alive) continue
            val b = e.body
            b.vx = e.dir * ENEMY_SPEED
            b.vy = min(b.vy + GRAVITY * dt, MAX_FALL)
            if (moveX(b, b.vx * dt)) e.dir = -e.dir
            moveY(b, b.vy * dt)
            if (b.onGround) {
                val aheadX = if (e.dir > 0) b.x + b.w + 0.05f else b.x - 0.05f
                if (!solid(floor(aheadX).toInt(), floor(b.y + b.h + 0.1f).toInt())) e.dir = -e.dir
            }
            if (b.y > rows + 2f) {
                e.alive = false
                continue
            }
            if (overlaps(player, b)) {
                if (player.vy > 0f && player.y + player.h < b.y + 0.6f) {
                    e.alive = false
                    player.vy = JUMP_V * 0.6f
                    score += 100
                } else {
                    hurt()
                }
            }
        }
    }

    // ---- game loop ---------------------------------------------------------
    override fun run() {
        var last = System.nanoTime()
        var acc = 0f
        while (running) {
            val start = System.nanoTime()
            acc += min((start - last) / 1_000_000_000f, 0.1f)
            last = start
            while (acc >= STEP) {
                update(STEP)
                acc -= STEP
            }
            val canvas = holder.lockCanvas()
            if (canvas != null) {
                try {
                    render(canvas)
                } finally {
                    holder.unlockCanvasAndPost(canvas)
                }
            }
            val spentMs = (System.nanoTime() - start) / 1_000_000
            if (spentMs < 16) {
                try {
                    Thread.sleep(16 - spentMs)
                } catch (e: InterruptedException) {
                }
            }
        }
    }

    override fun surfaceCreated(sh: SurfaceHolder) {
        running = true
        thread = Thread(this).also { it.start() }
    }

    override fun surfaceChanged(sh: SurfaceHolder, format: Int, w: Int, h: Int) {}

    override fun surfaceDestroyed(sh: SurfaceHolder) {
        running = false
        thread?.join()
        thread = null
    }

    // ---- input -------------------------------------------------------------
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val d = resources.displayMetrics.density
        val btn = 76f * d
        val m = 20f * d
        val fw = w.toFloat()
        val fh = h.toFloat()
        leftBtn.set(m, fh - m - btn, m + btn, fh - m)
        rightBtn.set(m * 2 + btn, fh - m - btn, m * 2 + btn * 2, fh - m)
        val jb = btn * 1.25f
        jumpBtn.set(fw - m - jb, fh - m - jb, fw - m, fh - m)
    }

    private fun hit(r: RectF, x: Float, y: Float): Boolean {
        val slop = 8f * resources.displayMetrics.density
        return x >= r.left - slop && x <= r.right + slop && y >= r.top - slop && y <= r.bottom + slop
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val action = e.actionMasked
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            tapPending = true
        }
        var l = false
        var r = false
        var j = false
        if (action != MotionEvent.ACTION_CANCEL) {
            for (i in 0 until e.pointerCount) {
                val lifting = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP
                if (lifting && i == e.actionIndex) continue
                val x = e.getX(i)
                val y = e.getY(i)
                if (hit(leftBtn, x, y)) l = true
                if (hit(rightBtn, x, y)) r = true
                if (hit(jumpBtn, x, y)) j = true
            }
        }
        leftHeld = l
        rightHeld = r
        jumpHeld = j
        return true
    }

    // ---- rendering ---------------------------------------------------------
    private fun text(
        c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int,
        align: Paint.Align = Paint.Align.CENTER
    ) {
        p.style = Paint.Style.FILL
        p.color = color
        p.textSize = size
        p.textAlign = align
        p.isFakeBoldText = true
        c.drawText(s, x, y, p)
    }

    private fun render(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        scale = h / ROWS_VISIBLE
        val viewW = w / scale
        camX = (player.x + player.w / 2f - viewW * 0.4f).coerceIn(0f, max(0f, cols - viewW))

        c.drawColor(sky)
        p.style = Paint.Style.FILL
        p.isFakeBoldText = false

        // parallax clouds
        p.color = Color.argb(200, 255, 255, 255)
        val span = viewW + 8f
        for (i in 0 until 6) {
            val raw = i * 9f - camX * 0.3f
            val cx = (((raw % span) + span) % span - 4f) * scale
            val cy = (1.2f + (i % 3) * 1.1f) * scale
            c.drawCircle(cx, cy, scale * 0.6f, p)
            c.drawCircle(cx + scale * 0.7f, cy + scale * 0.1f, scale * 0.45f, p)
            c.drawCircle(cx - scale * 0.7f, cy + scale * 0.1f, scale * 0.45f, p)
        }

        // tiles
        val c0 = max(0, floor(camX).toInt())
        val c1 = min(cols - 1, floor(camX + viewW).toInt())
        for (r in 0 until rows) {
            for (col in c0..c1) {
                val ch = grid[r][col]
                if (ch == '.') continue
                val sx = (col - camX) * scale
                val sy = r * scale
                when (ch) {
                    '#' -> {
                        p.color = dirt
                        c.drawRect(sx, sy, sx + scale + 1f, sy + scale + 1f, p)
                        if (r == 0 || grid[r - 1][col] != '#') {
                            p.color = grass
                            c.drawRect(sx, sy, sx + scale + 1f, sy + scale * 0.25f, p)
                        }
                    }
                    'o' -> {
                        p.color = gold
                        val bob = sin(time * 4f + col) * scale * 0.05f
                        c.drawCircle(sx + scale / 2f, sy + scale / 2f + bob, scale * 0.22f, p)
                    }
                    '^' -> {
                        p.color = Color.rgb(158, 158, 158)
                        path.reset()
                        path.moveTo(sx, sy + scale)
                        path.lineTo(sx + scale * 0.25f, sy + scale * 0.5f)
                        path.lineTo(sx + scale * 0.5f, sy + scale)
                        path.lineTo(sx + scale * 0.75f, sy + scale * 0.5f)
                        path.lineTo(sx + scale, sy + scale)
                        path.close()
                        c.drawPath(path, p)
                    }
                    'F' -> {
                        p.color = Color.rgb(224, 224, 224)
                        c.drawRect(sx + scale * 0.45f, sy - scale, sx + scale * 0.55f, sy + scale, p)
                        p.color = Color.rgb(229, 57, 53)
                        path.reset()
                        path.moveTo(sx + scale * 0.55f, sy - scale)
                        path.lineTo(sx + scale * 1.2f, sy - scale * 0.7f)
                        path.lineTo(sx + scale * 0.55f, sy - scale * 0.4f)
                        path.close()
                        c.drawPath(path, p)
                    }
                }
            }
        }

        // enemies
        for (e in enemies) {
            if (!e.alive) continue
            val b = e.body
            val ex = (b.x - camX) * scale
            val ey = b.y * scale
            rect.set(ex, ey, ex + b.w * scale, ey + b.h * scale)
            p.color = Color.rgb(229, 57, 53)
            c.drawRoundRect(rect, scale * 0.2f, scale * 0.2f, p)
            p.color = Color.WHITE
            c.drawCircle(ex + b.w * scale * 0.3f, ey + b.h * scale * 0.35f, scale * 0.1f, p)
            c.drawCircle(ex + b.w * scale * 0.7f, ey + b.h * scale * 0.35f, scale * 0.1f, p)
            p.color = Color.BLACK
            c.drawCircle(ex + b.w * scale * 0.3f + e.dir * scale * 0.03f, ey + b.h * scale * 0.35f, scale * 0.05f, p)
            c.drawCircle(ex + b.w * scale * 0.7f + e.dir * scale * 0.03f, ey + b.h * scale * 0.35f, scale * 0.05f, p)
        }

        // player (blinks while invulnerable)
        if (invuln <= 0f || (time * 12f).toInt() % 2 == 0) {
            val px = (player.x - camX) * scale
            val py = player.y * scale
            rect.set(px, py, px + player.w * scale, py + player.h * scale)
            p.color = Color.rgb(57, 73, 171)
            c.drawRoundRect(rect, scale * 0.15f, scale * 0.15f, p)
            val eyeX = if (facing > 0) px + player.w * scale * 0.68f else px + player.w * scale * 0.32f
            val eyeY = py + player.h * scale * 0.3f
            p.color = Color.WHITE
            c.drawCircle(eyeX, eyeY, scale * 0.1f, p)
            p.color = Color.BLACK
            c.drawCircle(eyeX + facing * scale * 0.03f, eyeY, scale * 0.05f, p)
        }

        // HUD
        val hud = scale * 0.5f
        text(c, "Score " + score, scale * 0.3f, hud + scale * 0.1f, hud, Color.WHITE, Paint.Align.LEFT)
        text(c, "Level " + (levelIndex + 1), w / 2f, hud + scale * 0.1f, hud, Color.WHITE)
        text(c, "Lives " + lives, w - scale * 0.3f, hud + scale * 0.1f, hud, Color.WHITE, Paint.Align.RIGHT)

        if (state == State.PLAYING) drawControls(c)

        when (state) {
            State.MENU -> overlay(c, "POCKET PLATFORMER", "Tap to start   -   Best " + best)
            State.LEVEL_DONE -> overlay(c, "LEVEL COMPLETE!", "Score " + score + "   -   Tap for next level")
            State.GAME_OVER -> overlay(c, "GAME OVER", "Score " + score + "   Best " + best + "   -   Tap")
            State.WON -> overlay(c, "YOU WIN!", "Score " + score + "   Best " + best + "   -   Tap")
            State.PLAYING -> {}
        }
    }

    private fun overlay(c: Canvas, title: String, sub: String) {
        p.style = Paint.Style.FILL
        p.color = Color.argb(150, 0, 0, 0)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        text(c, title, width / 2f, height * 0.45f, scale * 1.1f, Color.WHITE)
        text(c, sub, width / 2f, height * 0.6f, scale * 0.5f, Color.WHITE)
    }

    private fun drawControls(c: Canvas) {
        drawButton(c, leftBtn, leftHeld, 0)
        drawButton(c, rightBtn, rightHeld, 1)
        drawButton(c, jumpBtn, jumpHeld, 2)
    }

    private fun drawButton(c: Canvas, r: RectF, pressed: Boolean, kind: Int) {
        p.style = Paint.Style.FILL
        p.color = Color.argb(if (pressed) 150 else 80, 255, 255, 255)
        c.drawRoundRect(r, r.width() * 0.25f, r.width() * 0.25f, p)
        p.color = Color.argb(200, 0, 0, 0)
        val cx = r.centerX()
        val cy = r.centerY()
        val s = r.width() * 0.22f
        path.reset()
        when (kind) {
            0 -> {
                path.moveTo(cx - s, cy)
                path.lineTo(cx + s, cy - s)
                path.lineTo(cx + s, cy + s)
            }
            1 -> {
                path.moveTo(cx + s, cy)
                path.lineTo(cx - s, cy - s)
                path.lineTo(cx - s, cy + s)
            }
            else -> {
                path.moveTo(cx, cy - s)
                path.lineTo(cx - s, cy + s)
                path.lineTo(cx + s, cy + s)
            }
        }
        path.close()
        c.drawPath(path, p)
    }
}
