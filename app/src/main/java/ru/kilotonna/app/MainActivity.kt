package ru.kilotonna.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.Chronometer
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.round

private object Palette {
    const val bg = 0xFF000000.toInt()
    const val surface = 0xFF101110.toInt()
    const val raised = 0xFF191B19.toInt()
    const val line = 0xFF292C28.toInt()
    const val text = 0xFFF4F5F1.toInt()
    const val muted = 0xFFA2A69F.toInt()
    const val lime = 0xFFCCFF00.toInt()
    const val blue = 0xFF41C9FF.toInt()
    const val amber = 0xFFFFB547.toInt()
    const val red = 0xFFFF6B5C.toInt()
    const val purple = 0xFFC6A0FF.toInt()
}

private data class Exercise(
    val id: Long, val day: Int, val name: String, val type: String,
    val sets: Int, val reps: Int, val weight: Double, val duration: Int,
    val distance: Double, val rest: Int, val progress: Double, val progressMetric: String
)
private data class SetLog(val setIndex: Int, val reps: Int, val weight: Double, val duration: Int, val distance: Double)
private data class Session(val id: Long, val day: Int, val startedAt: Long, val finishedAt: Long)

private data class ResultRow(val session:Long,val time:Long,val end:Long,val title:String,val kind:String,val r:SetLog)

private class TrainingDb(context: Context) : SQLiteOpenHelper(context, "kilotonna.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE exercises(id INTEGER PRIMARY KEY AUTOINCREMENT, day INTEGER NOT NULL, name TEXT NOT NULL, type TEXT NOT NULL, sets INTEGER NOT NULL, reps INTEGER NOT NULL, weight REAL NOT NULL, duration INTEGER NOT NULL, distance REAL NOT NULL, rest INTEGER NOT NULL, progress REAL NOT NULL, progress_metric TEXT NOT NULL, position INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE sessions(id INTEGER PRIMARY KEY AUTOINCREMENT, day INTEGER NOT NULL, started_at INTEGER NOT NULL, finished_at INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE set_logs(id INTEGER PRIMARY KEY AUTOINCREMENT, session_id INTEGER NOT NULL REFERENCES sessions(id) ON DELETE CASCADE, exercise_id INTEGER NOT NULL REFERENCES exercises(id) ON DELETE CASCADE, set_index INTEGER NOT NULL, reps INTEGER NOT NULL, weight REAL NOT NULL, duration INTEGER NOT NULL, distance REAL NOT NULL, logged_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE settings(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        db.execSQL("CREATE INDEX idx_exercises_day ON exercises(day, position)")
        db.execSQL("CREATE INDEX idx_logs_session ON set_logs(session_id, exercise_id, set_index)")
        addTrainingData(db)
        createSessionPlans(db)
    }
    private fun addTrainingData(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE set_logs ADD COLUMN title TEXT")
        db.execSQL("ALTER TABLE set_logs ADD COLUMN kind TEXT")
        db.execSQL("""UPDATE set_logs SET
            title=(SELECT name FROM exercises WHERE id=set_logs.exercise_id),
            kind=(SELECT type FROM exercises WHERE id=set_logs.exercise_id)""")
        db.execSQL("""CREATE TRIGGER snapshot AFTER INSERT ON set_logs BEGIN
            UPDATE set_logs SET title=(SELECT name FROM exercises WHERE id=NEW.exercise_id),
                kind=(SELECT type FROM exercises WHERE id=NEW.exercise_id) WHERE id=NEW.id;
            END""")
        db.execSQL("""CREATE TABLE targets(exercise_id INTEGER, ordinal INTEGER, reps INTEGER,
            weight REAL, duration INTEGER, distance REAL, PRIMARY KEY(exercise_id,ordinal))""")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion:Int, newVersion:Int) {
        if(oldVersion<2) addTrainingData(db)
        if(oldVersion<3) createSessionPlans(db)
    }

    fun targets(e:Exercise, db:SQLiteDatabase=readableDatabase):List<SetLog> {
        val result=mutableListOf<SetLog>()
        db.rawQuery("SELECT ordinal,reps,weight,duration,distance FROM targets WHERE exercise_id=? ORDER BY ordinal",arrayOf(e.id.toString())).use {
            while(it.moveToNext()) result.add(SetLog(it.getInt(0),it.getInt(1),it.getDouble(2),it.getInt(3),it.getDouble(4)))
        }
        return result.ifEmpty { List(e.sets) { SetLog(it+1,e.reps,e.weight,e.duration,e.distance) } }
    }

    fun savePlan(e:Exercise, rows:List<SetLog>) {
        val db=writableDatabase
        db.beginTransaction()
        try {
            val first=rows.first()
            val id=saveExercise(e.copy(sets=rows.size,reps=first.reps,weight=first.weight,duration=first.duration,distance=first.distance))
            check(id>0)
            db.delete("targets","exercise_id=?",arrayOf(id.toString()))
            rows.forEachIndexed { i,r ->
                db.execSQL("INSERT INTO targets VALUES(?,?,?,?,?,?)",arrayOf<Any>(id,i+1,r.reps,r.weight,r.duration,r.distance))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun results():List<ResultRow> {
        val rows=mutableListOf<ResultRow>()
        readableDatabase.rawQuery("""SELECT s.id,s.started_at,s.finished_at,l.title,l.kind,
            l.set_index,l.reps,l.weight,l.duration,l.distance FROM sessions s
            JOIN set_logs l ON l.session_id=s.id WHERE s.finished_at>0
            ORDER BY s.started_at,l.exercise_id,l.set_index""",null).use {
            while(it.moveToNext()) rows.add(ResultRow(it.getLong(0),it.getLong(1),it.getLong(2),
                it.getString(3) ?: "Удалённое упражнение",it.getString(4) ?: "unknown",
                SetLog(it.getInt(5),it.getInt(6),it.getDouble(7),it.getInt(8),it.getDouble(9))))
        }
        return rows
    }
    fun seed(day: Int) {
        if (setting("seeded","0")=="1") return
        setSetting("seeded","1")
        if (allExercises().isNotEmpty() || history().isNotEmpty()) return
        saveExercise(Exercise(0, day, "Жим лёжа", "weight", 4, 8, 60.0, 0, 0.0, 90, 5.0, "weight"))
        saveExercise(Exercise(0, day, "Тяга верхнего блока", "weight", 3, 10, 45.0, 0, 0.0, 75, 5.0, "weight"))
        saveExercise(Exercise(0, day, "Планка", "timed", 3, 0, 0.0, 45, 0.0, 45, 5.0, "duration"))
    }
    fun allExercises(): List<Exercise> = queryExercises(null)
    fun exercises(day: Int): List<Exercise> = queryExercises(day)
    private fun queryExercises(day: Int?, db:SQLiteDatabase=readableDatabase): List<Exercise> {
        val result = mutableListOf<Exercise>()
        val c = db.query("exercises", null, if(day == null) null else "day=?", if(day == null) null else arrayOf(day.toString()), null, null, "position,id")
        c.use { while (it.moveToNext()) result.add(Exercise(it.getLong(it.getColumnIndexOrThrow("id")), it.getInt(it.getColumnIndexOrThrow("day")), it.getString(it.getColumnIndexOrThrow("name")), it.getString(it.getColumnIndexOrThrow("type")), it.getInt(it.getColumnIndexOrThrow("sets")), it.getInt(it.getColumnIndexOrThrow("reps")), it.getDouble(it.getColumnIndexOrThrow("weight")), it.getInt(it.getColumnIndexOrThrow("duration")), it.getDouble(it.getColumnIndexOrThrow("distance")), it.getInt(it.getColumnIndexOrThrow("rest")), it.getDouble(it.getColumnIndexOrThrow("progress")), it.getString(it.getColumnIndexOrThrow("progress_metric")))) }
        return result
    }
    fun saveExercise(e: Exercise): Long {
        val v = ContentValues().apply { put("day",e.day);put("name",e.name);put("type",e.type);put("sets",e.sets);put("reps",e.reps);put("weight",e.weight);put("duration",e.duration);put("distance",e.distance);put("rest",e.rest);put("progress",e.progress);put("progress_metric",e.progressMetric) }
        if(e.id == 0L) { v.put("position", exercises(e.day).size); return writableDatabase.insert("exercises", null, v) }
        writableDatabase.update("exercises", v, "id=?", arrayOf(e.id.toString())); return e.id
    }
    private fun createSessionPlans(db:SQLiteDatabase) {
        db.execSQL("DROP TRIGGER IF EXISTS snapshot")
        db.execSQL("""CREATE TABLE session_targets(
            session_id INTEGER NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
            exercise_id INTEGER NOT NULL, position INTEGER NOT NULL, title TEXT NOT NULL,
            kind TEXT NOT NULL, rest INTEGER NOT NULL, ordinal INTEGER NOT NULL,
            reps INTEGER NOT NULL, weight REAL NOT NULL, duration INTEGER NOT NULL, distance REAL NOT NULL,
            PRIMARY KEY(session_id,exercise_id,ordinal))""")
        db.execSQL("DELETE FROM set_logs WHERE id NOT IN (SELECT MAX(id) FROM set_logs GROUP BY session_id,exercise_id,set_index)")
        db.execSQL("CREATE UNIQUE INDEX one_log_per_set ON set_logs(session_id,exercise_id,set_index)")
        db.execSQL("CREATE INDEX session_history ON sessions(started_at)")
        db.rawQuery("SELECT id,day FROM sessions WHERE finished_at=0",null).use {
            while(it.moveToNext()) freeze(db,it.getLong(0),it.getInt(1))
        }
    }

    private fun freeze(db:SQLiteDatabase,session:Long,day:Int) {
        queryExercises(day,db).forEachIndexed { pos,e ->
            targets(e,db).forEach { r ->
                db.execSQL("INSERT INTO session_targets VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                    arrayOf<Any>(session,e.id,pos,e.name,e.type,e.rest,r.setIndex,r.reps,r.weight,r.duration,r.distance))
            }
        }
    }

    fun workout(session:Long):List<Pair<Exercise,List<SetLog>>> {
        val groups=linkedMapOf<Long,Pair<Exercise,MutableList<SetLog>>>()
        readableDatabase.rawQuery("""SELECT exercise_id,title,kind,rest,ordinal,reps,weight,duration,distance
            FROM session_targets WHERE session_id=? ORDER BY position,ordinal""",arrayOf(session.toString())).use { c ->
            while(c.moveToNext()) {
                val id=c.getLong(0)
                val entry=groups.getOrPut(id) {
                    Exercise(id,0,c.getString(1),c.getString(2),0,0,0.0,0,0.0,c.getInt(3),0.0,"") to mutableListOf<SetLog>()
                }
                entry.second.add(SetLog(c.getInt(4),c.getInt(5),c.getDouble(6),c.getInt(7),c.getDouble(8)))
            }
        }
        return groups.values.map { (e,sets)-> e.copy(sets=sets.size) to sets }
    }

    fun copyDay(from:Int,to:Int) {
        val db=writableDatabase
        db.beginTransaction()
        try {
            exercises(from).forEach { e -> savePlan(e.copy(id=0,day=to),targets(e)) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun deleteExercise(id:Long) {
        // Keep the referenced row for older logs. Only 0..6 are weekly templates.
        writableDatabase.execSQL("UPDATE exercises SET day=-1 WHERE id=?",arrayOf<Any>(id))
    }

    fun startSession(day:Int):Long {
        activeSession(day)?.let { return it }
        val db=writableDatabase
        db.beginTransaction()
        try {
            val session=db.insertOrThrow("sessions",null,ContentValues().apply {
                put("day",day);put("started_at",System.currentTimeMillis())
            })
            freeze(db,session,day)
            db.setTransactionSuccessful()
            return session
        } finally { db.endTransaction() }
    }
    fun sessionStart(id:Long):Long =
        readableDatabase.rawQuery("SELECT started_at FROM sessions WHERE id=?",arrayOf(id.toString())).use {
            check(it.moveToFirst())
            it.getLong(0)
        }
    fun activeSession(day: Int): Long? {
        val c = readableDatabase.rawQuery("SELECT id FROM sessions WHERE day=? AND finished_at=0 ORDER BY id DESC LIMIT 1", arrayOf(day.toString()))
        c.use { return if(it.moveToFirst()) it.getLong(0) else null }
    }
    fun logs(sessionId: Long, exerciseId: Long): List<SetLog> {
        val out=mutableListOf<SetLog>(); val c=readableDatabase.rawQuery("SELECT set_index,reps,weight,duration,distance FROM set_logs WHERE session_id=? AND exercise_id=? ORDER BY set_index", arrayOf(sessionId.toString(), exerciseId.toString()))
        c.use { while(it.moveToNext()) out.add(SetLog(it.getInt(0),it.getInt(1),it.getDouble(2),it.getInt(3),it.getDouble(4))) }; return out
    }
    fun record(session:Long,e:Exercise,set:Int,reps:Int,weight:Double,duration:Int,distance:Double) {
        writableDatabase.insertOrThrow("set_logs",null,ContentValues().apply {
            put("session_id",session);put("exercise_id",e.id);put("set_index",set)
            put("title",e.name);put("kind",e.type)
            put("reps",reps);put("weight",weight);put("duration",duration);put("distance",distance)
            put("logged_at",System.currentTimeMillis())
        })
    }
    fun undo(session:Long,exercise:Long,ordinal:Int) {
        writableDatabase.delete("set_logs","session_id=? AND exercise_id=? AND set_index=?",
            arrayOf(session.toString(),exercise.toString(),ordinal.toString()))
    }
    fun finish(session: Long) { writableDatabase.update("sessions", ContentValues().apply { put("finished_at",System.currentTimeMillis()) }, "id=?", arrayOf(session.toString())) }
    fun history(): List<Session> {
        val out=mutableListOf<Session>(); val c=readableDatabase.rawQuery("SELECT id,day,started_at,finished_at FROM sessions ORDER BY started_at DESC",null)
        c.use { while(it.moveToNext()) out.add(Session(it.getLong(0),it.getInt(1),it.getLong(2),it.getLong(3))) }; return out
    }
    fun setting(key: String, default: String): String { val c=readableDatabase.rawQuery("SELECT value FROM settings WHERE key=?", arrayOf(key)); c.use { return if(it.moveToFirst()) it.getString(0) else default } }
    fun setSetting(key: String, value: String) { writableDatabase.insertWithOnConflict("settings",null,ContentValues().apply { put("key",key);put("value",value) },SQLiteDatabase.CONFLICT_REPLACE) }
}

class MainActivity : Activity() {
    private lateinit var db: TrainingDb
    private lateinit var root: LinearLayout
    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView
    private val handler=Handler(Looper.getMainLooper())
    private var selectedDay=weekdayIndex()
    private var currentTab="week"
    private var selectedSession: Long?=null
    private var timerStrip: LinearLayout?=null
    private var countdown: Countdown?=null
    private val days=listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс")
    private val timerTick=object:Runnable {
        override fun run() {
            updateTimer()
            if(timerEnd()>0) handler.postDelayed(this,500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) { setTheme(R.style.AppTheme);super.onCreate(savedInstanceState); window.statusBarColor=Palette.bg;window.navigationBarColor=Palette.bg;window.decorView.systemUiVisibility=0
        db=TrainingDb(this); selectedDay=(savedInstanceState?.getInt("day") ?: intent.getIntExtra("day",weekdayIndex())).coerceIn(0,6)
        selectedSession=savedInstanceState?.getLong("session")?.takeIf { it>0 }
        currentTab=savedInstanceState?.getString("tab") ?: "week"
        workoutScroll=savedInstanceState?.getInt("position") ?: 0
        db.seed(selectedDay); buildShell(); render() }
    override fun onSaveInstanceState(outState:Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("session",selectedSession ?: 0L)
        outState.putInt("position",scroll.scrollY)
        outState.putString("tab",currentTab)
        outState.putInt("day",selectedDay)
    }
    override fun onResume() { super.onResume(); handler.removeCallbacks(timerTick);handler.post(timerTick) }
    override fun onPause() { handler.removeCallbacks(timerTick); super.onPause() }
    override fun onDestroy() { handler.removeCallbacks(timerTick);db.close();super.onDestroy() }

    private fun buildShell() {
        root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setBackgroundColor(Palette.bg);fitsSystemWindows=true }
        setContentView(root)
    }
    private var summary: String? = null
    private val compact get() = resources.configuration.screenWidthDp < 340
    private val tones = listOf(Palette.lime,Palette.blue,Palette.purple)

    private inner class Countdown : View(this@MainActivity) {
        private val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color=Palette.bg
            typeface=Typeface.MONOSPACE
            textAlign=android.graphics.Paint.Align.CENTER
        }
        private var digits=""
        private var fraction=1f
        fun update(seconds:Long,length:Int) {
            digits=String.format(Locale.US,"%02d:%02d",seconds/60,seconds%60)
            contentDescription="Осталось $digits"
            fraction=(seconds.toFloat()/length).coerceIn(0f,1f)
            invalidate()
        }
        override fun onDraw(canvas:android.graphics.Canvas) {
            paint.textSize=dp(26).toFloat()
            val w=width.toFloat()
            paint.textSize*=minOf(1f,w/paint.measureText(digits).coerceAtLeast(1f))
            val fm=paint.fontMetrics
            canvas.drawText(digits,w/2,(height-dp(6)-fm.ascent-fm.descent)/2,paint)
            val h=dp(4).toFloat()
            paint.color=0x33000000
            canvas.drawRoundRect(0f,height-h,w,height.toFloat(),h,h,paint)
            paint.color=Palette.bg
            canvas.drawRoundRect(0f,height-h,w*fraction,height.toFloat(),h,h,paint)
        }
    }

    private fun attachTimer(strip:LinearLayout) {
        timerStrip?.let { root.removeView(it) }
        timerStrip=strip
        root.addView(strip,0,LinearLayout.LayoutParams(-1,-2))
    }

    private fun showWorkoutTime(session:Long) {
        val elapsed=(System.currentTimeMillis()-db.sessionStart(session)).coerceAtLeast(0L)
        val strip=column().apply {
            gravity=Gravity.CENTER
            setBackgroundColor(Palette.lime)
            setPadding(dp(10),dp(2),dp(10),dp(2))
            addView(text("Тренировка",12,Palette.bg,true))
            addView(Chronometer(this@MainActivity).apply {
                gravity=Gravity.CENTER
                typeface=Typeface.MONOSPACE
                setTextColor(Palette.bg)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,26f)
                base=SystemClock.elapsedRealtime()-elapsed
                start()
            },-1,dp(36))
        }
        attachTimer(strip)
    }

    private fun showRest() {
        val strip=row().apply {
            gap(6)
            setBackgroundColor(Palette.amber)
            setPadding(dp(10),dp(2),dp(8),dp(2))
        }
        val clock=column()
        clock.addView(text("Отдых",12,Palette.bg,true).apply { gravity=Gravity.CENTER })
        countdown=Countdown().also { clock.addView(it,-1,dp(36)) }
        strip.addView(clock,share())
        fun control(label:String,description:String,action:()->Unit) {
            strip.addView(button(label,Color.TRANSPARENT,Palette.bg,action).apply {
                contentDescription=description
                setPadding(0,0,0,0)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,18f)
            },dp(48),dp(48))
        }
        control("−15","Уменьшить отдых на 15 секунд"){adjustRest(-15)}
        control("+15","Добавить 15 секунд отдыха"){adjustRest(15)}
        control("×","Пропустить отдых"){stopRest()}
        attachTimer(strip)
        handler.removeCallbacks(timerTick)
        timerTick.run()
    }

    private fun LinearLayout.gap(size:Int) {
        dividerDrawable=GradientDrawable().apply { setColor(Color.TRANSPARENT);setSize(dp(size),dp(size)) }
        showDividers=LinearLayout.SHOW_DIVIDER_MIDDLE
    }
    private fun row() = LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
    private fun share() = LinearLayout.LayoutParams(0,-2,1f)
    private fun quiet(label:String, action:()->Unit) = button(label,Palette.line,Palette.text,action)
    private fun primary(label:String, action:()->Unit) {
        root.addView(actionButton(label,Palette.lime,action),LinearLayout.LayoutParams(-1,-2).apply {
            setMargins(dp(16),dp(8),dp(16),dp(8))
        })
    }
    private fun heading(label:String) { body.addView(text(label,if(compact)26 else 32,Palette.text,true,0,8,0,12)) }
    private fun render() {
        root.removeAllViews()
        timerStrip=null
        countdown=null
        scroll=ScrollView(this).apply { isFillViewport=true }
        body=column().apply { gap(12);setPadding(dp(16),dp(12),dp(16),dp(12)) }
        scroll.addView(body)
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        when(currentTab) {
            "history" -> { heading("История"); historyScreen() }
            "profile" -> { heading("Профиль");profile() }
            "settings" -> { heading("Настройки"); settingsScreen() }
            else -> selectedSession?.let { workoutContent(it) } ?: home()
        }
        if(selectedSession==null) {
            val nav=row()
            listOf("week" to "План","history" to "История","profile" to "Профиль").forEach { (key,title) ->
                val selected=currentTab==key
                val symbol=when(key) {
                    "week" -> R.drawable.ic_plan
                    "history" -> R.drawable.ic_history
                    else -> R.drawable.ic_profile
                }
                nav.addView(button(title,if(selected) Palette.line else Palette.bg,if(selected) Palette.lime else Palette.muted) {
                    currentTab=key; summary=null; render()
                }.apply { isSelected=selected
                    textSize=if(compact)12f else 13f
                    setPadding(0,dp(6),0,dp(6))
                    val icon=getDrawable(symbol)?.mutate()
                    icon?.setTint(if(selected) Palette.lime else Palette.muted)
                    setCompoundDrawablesWithIntrinsicBounds(null,icon,null,null)
                    compoundDrawablePadding=dp(2) },share())
            }
            root.addView(nav,LinearLayout.LayoutParams(-1,-2).apply { setMargins(dp(8),0,dp(8),dp(8)) })
        }
    }
    private val weekdays=listOf("Понедельник","Вторник","Среда","Четверг","Пятница","Суббота","Воскресенье")
    private fun home() {
        val plans=days.indices.map { db.exercises(it) }
        val plan=plans[selectedDay]
        val active=db.activeSession(selectedDay)
        val title=row()
        title.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_tanker)
            contentDescription="Танкер"
        },LinearLayout.LayoutParams(dp(44),dp(44)).apply { rightMargin=dp(8) })
        title.addView(text("План недели",if(compact)23 else 30,Palette.text,true),share())
        body.addView(title)
        val week=row()
        days.forEachIndexed { i,d ->
            val selected=i==selectedDay
            val hasPlan=plans[i].isNotEmpty()
            val item=button(d+(if(hasPlan)"\n●" else "\n–"),if(selected)Palette.lime else Palette.surface,
                if(selected)Palette.bg else Palette.text) {
                selectedDay=i;render()
            }.apply {
                setPadding(0,dp(6),0,dp(6));isSelected=selected;setSingleLine(false);gravity=Gravity.CENTER
                textSize=if(compact)13f else 15f
                contentDescription=weekdays[i]+if(hasPlan)" · есть план" else " · без плана"
            }
            week.addView(item,share().apply { setMargins(dp(1),0,dp(1),0) })
        }
        body.addView(week)
        body.addView(text(weekdays[selectedDay],24,Palette.text,true))
        body.addView(text("Каждую неделю"+if(selectedDay==weekdayIndex())" · сегодня" else "",15,Palette.muted))
        if(active!=null) body.addView(text("Изменения плана будут действовать со следующей тренировки.",14,Palette.amber,false,0,0,0,12))
        if(plan.isEmpty()) {
            body.addView(text("Пока нет упражнений",17,Palette.muted,false,0,12,0,12))
            if(active!=null) body.addView(quiet("Добавить упражнение"){exerciseForm(selectedDay,null)})
            if(plans.any { it.isNotEmpty() }) body.addView(quiet("Скопировать другой день"){
                val options=plans.indices.filter { plans[it].isNotEmpty() }
                AlertDialog.Builder(this).setTitle("Откуда взять план?")
                    .setItems(options.map { weekdays[it] }.toTypedArray()){_,n->
                        db.copyDay(options[n],selectedDay);render()
                    }.show().styleDialog()
            })
            if(active==null) {
                primary("Добавить упражнение"){ exerciseForm(selectedDay,null) }
                return
            }
        } else {
            val bar=row()
            bar.addView(text("Подходы · ${plan.sumOf { it.sets }}",17,Palette.text,true),share())
            bar.addView(button("＋ Добавить",Palette.line,Palette.lime){exerciseForm(selectedDay,null)})
            body.addView(bar)
            card {
                plan.forEachIndexed { i,e ->
                    val line=row()
                    line.addView(View(this@MainActivity).apply { background=shape(tones[i%3],tones[i%3],3) },dp(6),dp(32))
                    val labels=column()
                    labels.addView(text(e.name,17,Palette.text,true,12,10))
                    labels.addView(text(exerciseSummary(e),14,Palette.muted,false,12,2,0,10))
                    line.addView(labels,share())
                    line.addView(text("›",24,Palette.muted))
                    line.setOnClickListener {
                        AlertDialog.Builder(this@MainActivity).setTitle(e.name)
                            .setItems(arrayOf("Изменить","Увеличить на ${e.progress.clean()}%","Удалить из плана")) { _,n ->
                                when(n) {
                                    0 -> exerciseForm(selectedDay,e)
                                    1 -> progress(e)
                                    else -> confirmDelete(e)
                                }
                            }.show().styleDialog()
                    }
                    addView(line)
                }
            }
        }
        primary(if(active==null)"Начать тренировку" else "Продолжить тренировку") {
            workoutScroll=0;renderWorkout(active ?: db.startSession(selectedDay))
        }
    }
    private fun confirmDelete(e:Exercise) {
        AlertDialog.Builder(this).setTitle("Удалить «${e.name}» из плана?")
            .setNegativeButton("Отмена",null)
            .setPositiveButton("Удалить") { _,_ -> db.deleteExercise(e.id);render() }
            .show().styleDialog()
    }
    private fun renderWorkout(session:Long) { selectedSession=session;currentTab="week";render() }
    private var workoutScroll=0
    private fun workoutContent(session:Long) {
        val plan=db.workout(session)
        val logs=plan.associate { it.first.id to db.logs(session,it.first.id) }
        val count=logs.values.sumOf { it.size }
        val total=plan.sumOf { it.second.size }
        val bar=row().apply { gap(8) }
        bar.addView(quiet("План"){ selectedSession=null;render() },share())
        bar.addView(quiet(if(compact || resources.configuration.fontScale>1.15f)"Готово" else "Завершить"){ finishWorkout(session,count,total) },share())
        body.addView(bar)
        val resting=timerEnd()>System.currentTimeMillis() && db.setting("timer_session","")=="$session"
        if(resting) showRest() else showWorkoutTime(session)
        heading(weekdays[selectedDay])
        body.addView(text("Выполнено · $count из $total",15,Palette.muted,false,0,0,0,12))
        plan.forEach { (e,targets) ->
            val entries=logs.getValue(e.id)
            card {
                caption(e.name,19,Palette.text,true,0,0,0,8)
                targets.forEach { target ->
                    val n=target.setIndex
                    val done=entries.firstOrNull { it.setIndex==n }
                    val value=done ?: actual(e.type,target)
                    val label=if(e.type=="weight") "${value.weight.clean()} кг × ${value.reps}" else loggedSummary(e,value)
                    val line=row()
                    val action=button(if(done==null)"○  $n   $label" else "✓  $n   $label",
                        if(done==null) Palette.raised else 0xFF25300E.toInt(),
                        if(done==null) Palette.text else Palette.lime) {
                        workoutScroll=scroll.scrollY
                        if(done==null) saveSet(e,session,n,value.reps,value.weight,value.duration,value.distance)
                        else undo(session,e.id,n)
                    }.apply {
                        gravity=Gravity.START or Gravity.CENTER_VERTICAL
                        setPadding(dp(12),dp(8),dp(8),dp(8))
                        contentDescription=(if(done==null)"Отметить" else "Отменить")+" подход $n · $label"
                    }
                    line.addView(action,share())
                    if(done==null) {
                        line.addView(button("✎",Palette.surface,Palette.muted) {
                            workoutScroll=scroll.scrollY
                            logSet(e,session,target,entries.lastOrNull { it.setIndex<n })
                        }.apply { contentDescription="Изменить подход $n" },dp(48),-2)
                    }
                    addView(line,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(4) })
                }
            }
        }
        val list=scroll
        list.post { list.scrollTo(0,workoutScroll) }
        if(count>=total) primary("Завершить тренировку"){finishWorkout(session,count,total)}
    }
    private fun undo(session:Long,exercise:Long,ordinal:Int) {
        db.undo(session,exercise,ordinal)
        if(db.setting("timer_session","")=="$session" && db.setting("timer_exercise","")=="$exercise" &&
            db.setting("timer_set","")=="$ordinal") stopRest()
        render()
    }
    private fun saveSet(e:Exercise,session:Long,set:Int,reps:Int,weight:Double,duration:Int,distance:Double) {
        db.record(session,e,set,reps,weight,duration,distance)
        db.setSetting("timer_set",set.toString())
        db.setSetting("timer_exercise",e.id.toString())
        db.setSetting("timer_session","$session")
        startRest(e)
        renderWorkout(session)
    }
    private fun stopRest() {
        db.setSetting("timer_end","0")
        handler.removeCallbacks(timerTick)
        if(countdown!=null) {
            countdown=null
            selectedSession?.let { showWorkoutTime(it) }
        }
    }
    private fun finishWorkout(id:Long,count:Int,total:Int) {
        AlertDialog.Builder(this).setTitle("Завершить тренировку?").setMessage("Подходы · $count из $total")
            .setNegativeButton("Вернуться",null).setPositiveButton("Завершить"){_,_->
                stopRest();db.finish(id);selectedSession=null;workoutScroll=0
                selectedDate="";month.timeInMillis=System.currentTimeMillis();month.set(Calendar.DAY_OF_MONTH,1)
                summary="Подходы · $count из $total   Поднято · ${tons(db.results().filter { it.session==id })}"
                currentTab="history";render()
            }.show().styleDialog()
    }
    override fun onBackPressed() {
        if(currentTab=="settings") { currentTab="profile";render();return }
        if(selectedSession!=null || currentTab!="week") {
            selectedSession=null;currentTab="week";summary=null;render()
        } else super.onBackPressed()
    }

    private fun column()=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun sheet(title:String, content:LinearLayout, submit:String, fitContent:Boolean=false, save:()->Unit) {
        val dialog=android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val frame=column().apply {
            background=shape(Palette.surface,Palette.line,26)
            setPadding(dp(16),dp(16),dp(16),dp(12))
            gap(12)
        }
        frame.caption(title,if(compact)21 else 24,Palette.text,true)
        content.gap(8)
        content.setPadding(0,0,0,dp(12))
        frame.addView(ScrollView(this).apply { addView(content) },LinearLayout.LayoutParams(-1,0,1f))
        val actions=row().apply { gap(8) }
        actions.addView(quiet("Отмена"){dialog.dismiss()},share())
        actions.addView(actionButton(submit,Palette.lime){dialog.dismiss();save()},LinearLayout.LayoutParams(0,-2,1.5f))
        frame.addView(actions)
        dialog.setContentView(frame)
        dialog.window?.apply {
            setGravity(Gravity.BOTTOM)
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(-1,if(fitContent) ViewGroup.LayoutParams.WRAP_CONTENT else (resources.configuration.screenHeightDp*resources.displayMetrics.density*.93f).toInt())
        }
        dialog.show()
    }
    private fun LinearLayout.stepper(label:String,initial:Double,step:Double,min:Double,limit:Double=100000.0,change:(Double)->Unit) {
        caption(label,14,Palette.muted,false,0,12,0,4)
        val line=row().apply { gap(8) }
        var value=initial.coerceAtLeast(min)
        lateinit var number:Button
        fun set(v:Double) {
            value=(round(v*100)/100).coerceIn(min,limit)
            number.text=value.clean().replace('.',',')
            change(value)
        }
        number=button("",Palette.bg,Palette.lime) {
            val input=EditText(this@MainActivity).apply {
                inputType=InputType.TYPE_CLASS_NUMBER or (if(step%1.0!=0.0) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
                setText(value.clean());selectAll()
            }
            val dialog=AlertDialog.Builder(this@MainActivity).setTitle(label).setView(input)
                .setNegativeButton("Отмена",null).setPositiveButton("Готово",null).show()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val v=input.text.toString().replace(',','.').toDoubleOrNull()
                if(v!=null && v in min..limit && (step%1.0!=0.0 || v%1.0==0.0)) {
                    set(v);dialog.dismiss()
                } else input.error="Проверь значение"
            }
        }
        set(value)
        line.addView(quiet("−"){set(value-step)}.apply { contentDescription="Уменьшить · $label" },dp(52),-2)
        line.addView(number,share())
        line.addView(quiet("+"){set(value+step)}.apply { contentDescription="Увеличить · $label" },dp(52),-2)
        addView(line)
    }
    private val plate get()=db.setting("plate_step","2.5").toDoubleOrNull() ?: 2.5
    private fun LinearLayout.parameters(type:String,initial:SetLog,change:(SetLog)->Unit) {
        var r=initial
        fun update(new:SetLog) { r=new;change(r) }
        if(type=="weight") stepper("Вес, кг",r.weight,plate,0.0){update(r.copy(weight=it))}
        if(type=="weight"||type=="bodyweight") stepper("Повторы",r.reps.toDouble(),1.0,1.0){update(r.copy(reps=it.toInt()))}
        if(type=="timed") stepper("Время, с",r.duration.toDouble(),5.0,1.0){update(r.copy(duration=it.toInt()))}
        if(type.startsWith("cardio")) stepper("Время, мин",r.duration.toDouble(),1.0,1.0){update(r.copy(duration=it.toInt()))}
        if(type=="cardio_distance") stepper("Дистанция, км",r.distance,0.1,0.01){update(r.copy(distance=it))}
    }
    private fun actual(type:String,r:SetLog)=if(type.startsWith("cardio")) r.copy(duration=r.duration*60) else r
    private fun logSet(e:Exercise,session:Long,goal:SetLog,previous:SetLog?) {
        val panel=column()
        var result=goal
        fun fields() {
            panel.removeAllViews()
            panel.caption(e.name,16,Palette.muted,true)
            if(previous!=null) panel.addView(quiet("Как в прошлом подходе"){
                result=previous.copy(setIndex=goal.setIndex,duration=if(e.type.startsWith("cardio")) previous.duration/60 else previous.duration)
                fields()
            })
            panel.parameters(e.type,result){result=it}
        }
        fields()
        sheet("Подход ${goal.setIndex}",panel,"Записать",fitContent=true) {
            val r=actual(e.type,result)
            saveSet(e,session,r.setIndex,r.reps,r.weight,r.duration,r.distance)
        }
    }
    private fun progress(e:Exercise) {
        val factor=1+e.progress/100
        val rows=db.targets(e).map { r ->
            when(e.type) {
                "weight" -> r.copy(weight=max(r.weight+plate,round(r.weight*factor/plate)*plate))
                "bodyweight" -> r.copy(reps=max(r.reps+1,kotlin.math.ceil(r.reps*factor).toInt()))
                "timed" -> r.copy(duration=max(r.duration+5,round(r.duration*factor).toInt()))
                "cardio_time" -> r.copy(duration=max(r.duration+1,round(r.duration*factor).toInt()))
                else -> r.copy(distance=max(r.distance+.05,round(r.distance*factor*100)/100))
            }
        }
        AlertDialog.Builder(this).setTitle("Новые цели · ${e.name}")
            .setMessage(rows.joinToString("\n") { "${it.setIndex}. ${loggedSummary(e,actual(e.type,it))}" })
            .setNegativeButton("Отмена",null).setPositiveButton("Применить"){_,_->db.savePlan(e,rows);render()}.show().styleDialog()
    }
    private fun startRest(e:Exercise) { if(e.rest<=0){stopRest();return}; db.setSetting("timer_length",e.rest.toString()); db.setSetting("timer_end",(System.currentTimeMillis()+e.rest*1000L).toString()) }
    private fun timerEnd()=db.setting("timer_end","0").toLongOrNull()?:0L
    private fun updateTimer() {
        val end=timerEnd()
        if(end<=0) return
        val left=max(0L,(end-System.currentTimeMillis()+999)/1000)
        if(left==0L) {
            vibrate()
            stopRest()
            return
        }
        countdown?.update(left,db.setting("timer_length","1").toInt().coerceAtLeast(1))
    }
    private fun adjustRest(seconds:Int) {
        val end=timerEnd()+seconds*1000L
        if(end<=System.currentTimeMillis()) { stopRest();return }
        db.setSetting("timer_length",max(1,db.setting("timer_length","1").toInt()+seconds).toString())
        db.setSetting("timer_end",end.toString())
        updateTimer()
    }
    private fun vibrate(){if(db.setting("haptics","true")=="true"){val v=getSystemService(VIBRATOR_SERVICE) as Vibrator;if(Build.VERSION.SDK_INT>=26){v.vibrate(VibrationEffect.createOneShot(120,VibrationEffect.DEFAULT_AMPLITUDE))}else{@Suppress("DEPRECATION") v.vibrate(120)}}}

    private val month=Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH,1) }
    private var selectedDate=""
    private var chartKey:Pair<String,String>?=null
    private fun date(time:Long,format:String)=SimpleDateFormat(format,Locale("ru")).format(Date(time))
    private fun tons(rows:List<ResultRow>):String {
        val kg=rows.sumOf { if(it.kind=="weight") it.r.weight*it.r.reps else 0.0 }
        return java.text.DecimalFormat("#,##0.#####",java.text.DecimalFormatSymbols(Locale("ru"))).format(kg/1000)+" т"
    }
    private fun historyScreen() {
        summary?.let { body.addView(text(it,17,Palette.lime,true,0,0,0,12)) }
        val rows=db.results()
        val byDate=rows.groupBy { date(it.time,"yyyy-MM-dd") }
        val prefix=date(month.timeInMillis,"yyyy-MM")
        val bar=row()
        fun move(n:Int) { month.add(Calendar.MONTH,n);selectedDate="";summary=null;render() }
        bar.addView(quiet("‹"){move(-1)}.apply { contentDescription="Предыдущий месяц" },dp(48),-2)
        bar.addView(text(date(month.timeInMillis,"LLLL yyyy"),17,Palette.text,true).apply { gravity=Gravity.CENTER },share())
        bar.addView(quiet("›"){move(1)}.apply { contentDescription="Следующий месяц" },dp(48),-2)
        body.addView(bar)
        val panel=column().apply { gap(4) }
        val offset=(month.get(Calendar.DAY_OF_WEEK)+5)%7
        val n=month.getActualMaximum(Calendar.DAY_OF_MONTH)
        val header=row()
        days.forEach { header.addView(text(it,13,Palette.muted).apply { gravity=Gravity.CENTER },share()) }
        panel.addView(header)
        val counts=byDate.filterKeys { it.startsWith(prefix) }
        val monthRows=counts.values.flatten()
        val sessions=monthRows.distinctBy { it.session }
        val minutes=sessions.sumOf { (it.end-it.time).coerceAtLeast(0L) }/60000
        card {
            caption("Поднято за месяц",14,Palette.muted)
            caption(tons(monthRows),32,Palette.lime,true)
            val stats=row()
            listOf("Дни" to counts.size,"Подходы" to monthRows.size,"Минуты" to minutes).forEach { (label,v) ->
                val item=column()
                item.addView(text(v.toString(),20,Palette.text,true,0,8))
                item.addView(text(label,13,Palette.muted))
                stats.addView(item,share())
            }
            addView(stats)
        }
        val peak=counts.values.maxOfOrNull { it.size } ?: 1
        repeat((offset+n+6)/7) { w ->
            val week=row()
            repeat(7) { d ->
                val num=w*7+d-offset+1
                if(num !in 1..n) week.addView(View(this),share())
                else {
                    val key="$prefix-${num.toString().padStart(2,'0')}"
                    val count=counts[key]?.size ?: 0
                    val bg=when {
                        count==0 -> Palette.surface
                        count*3<=peak -> 0xFF719C63.toInt()
                        count*3<=peak*2 -> 0xFFA3D853.toInt()
                        else -> Palette.lime
                    }
                    val cell=button(num.toString(),bg,if(count>0)Palette.bg else Palette.muted) {
                        selectedDate=key
                        val y=scroll.scrollY
                        render()
                        val view=scroll
                        view.post { view.scrollTo(0,y) }
                        val detail=counts[key].orEmpty()
                        val info=column()
                        info.setPadding(dp(20),0,dp(20),dp(16))
                        if(detail.isEmpty()) info.caption("Нет записанных подходов",16,Palette.muted)
                        detail.groupBy { it.session }.values.forEach { group ->
                            val start=group.first()
                            info.caption(date(start.time,"HH:mm")+" · "+((start.end-start.time)/60000)+" мин · "+tons(group),16,Palette.lime,true,0,12)
                            group.groupBy { it.title }.forEach { (name,sets) ->
                                info.caption(name,17,Palette.text,true,0,12)
                                sets.forEach { a -> info.caption("${a.r.setIndex}   ${formatSet(a.kind,a.r)}",15,Palette.muted,false,0,4) }
                            }
                        }
                        AlertDialog.Builder(this).setTitle("$num "+date(month.timeInMillis,"d MMMM").substringAfter(' '))
                            .setView(ScrollView(this).apply { addView(info) }).setPositiveButton("Готово",null).show().styleDialog()
                    }.apply {
                        setPadding(0,0,0,0);textSize=14f
                        background=shape(bg,if(key==selectedDate)Palette.blue else if(key==dateKey())Palette.text else bg,12)
                        isSelected=key==selectedDate
                        contentDescription="$key · подходы $count"
                        if(count>0) typeface=Typeface.DEFAULT_BOLD
                    }
                    week.addView(cell,share().apply { setMargins(dp(2),0,dp(2),0) })
                }
            }
            panel.addView(week)
        }
        body.addView(panel)
        body.addView(text(if(counts.isEmpty())"В этом месяце пока нет тренировок" else "Ярче — больше подходов. Нажми на день для деталей.",14,Palette.muted,false,0,8,0,16))
        db.history().filter { it.finishedAt==0L && date(it.startedAt,"yyyy-MM")==prefix }.forEach { s ->
            body.addView(quiet("Продолжить · ${date(s.startedAt,"d MMM HH:mm")}"){
                selectedDay=s.day;workoutScroll=0;renderWorkout(s.id)
            })
        }
        val choices=rows.filter { it.kind!="unknown" }.groupBy { it.title to it.kind }
        if(choices.isEmpty()) {
            body.addView(text("После первой тренировки здесь появится график.",15,Palette.muted))
            return
        }
        heading("Динамика")
        val keys=choices.keys.toList()
        val key=chartKey?.takeIf { it in keys } ?: keys.first()
        body.addView(quiet("${key.first}  ⌄"){
            AlertDialog.Builder(this).setItems(keys.map { it.first+" · "+typeNames[typeIds.indexOf(it.second)] }.toTypedArray()){_,i->
                chartKey=keys[i];val y=scroll.scrollY;render();scroll.post { scroll.scrollTo(0,y) }
            }.show()
        })
        val series=choices.getValue(key).groupBy { it.session }.values.map { group ->
            group.first().time to group.maxOf { a -> when(key.second) {
                "weight" -> a.r.weight
                "bodyweight" -> a.r.reps.toDouble()
                "timed" -> a.r.duration.toDouble()
                "cardio_time" -> a.r.duration/60.0
                else -> a.r.distance
            } }
        }.takeLast(if(compact)5 else 7)
        val unit=when(key.second){"weight"->"кг";"bodyweight"->"повт.";"timed"->"с";"cardio_time"->"мин";else->"км"}
        val peakValue=series.maxOf { it.second }.coerceAtLeast(.01)
        val change=series.last().second-series.first().second
        card {
            caption("Максимум за занятие",14,Palette.muted)
            caption("${series.last().second.clean()} $unit",28,Palette.text,true)
            if(series.size>1) caption("За период  ${if(change>0)"+" else ""}${change.clean()} $unit",15,Palette.blue)
            val columns=row()
            val recent=series
            recent.forEach { (time,value) ->
                val item=column()
                item.gravity=Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                item.addView(text(value.clean(),12,Palette.text,true,0,4,0,4))
                val color=if(value==peakValue)Palette.lime else Palette.blue
                item.addView(View(this@MainActivity).apply { background=shape(color,color,8) },
                    dp(16),dp(4+(76*value/peakValue).toInt()))
                item.addView(text(date(time,"dd.MM"),11,Palette.muted,false,0,6))
                columns.addView(item,share().apply { gravity=Gravity.BOTTOM })
            }
            addView(columns)
            addView(button("Все значения  ›",Palette.surface,Palette.lime) {
                val detail=series.joinToString("\n") { (time,v) -> date(time,"d MMM yy · HH:mm")+"   "+v.clean()+" "+unit }
                AlertDialog.Builder(this@MainActivity).setTitle(key.first).setMessage(detail).setPositiveButton("Готово",null).show()
            })
        }
    }
    private fun profile() {
        val rows=db.results()
        body.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_tanker);contentDescription="Танкер"
        },-1,dp(128))
        card {
            caption("Поднято за всё время",16,Palette.muted)
            caption(tons(rows),if(compact)30 else 40,Palette.lime,true)
            caption("В этом месяце · ${tons(rows.filter { date(it.time,"yyyy-MM")==date(System.currentTimeMillis(),"yyyy-MM") })}",16,Palette.muted)
            caption("Тренировок · ${rows.distinctBy { it.session }.size}",17,Palette.text,true,0,8)
            caption("Вес × повторы в завершённых тренировках. Указывай общий вес снаряда.",14,Palette.muted,false,0,8)
        }
        body.addView(quiet("Настройки"){ currentTab="settings";render() })
    }
    private fun settingsScreen() {
        card {
            addView(quiet("Изменить план недели") {
                AlertDialog.Builder(this@MainActivity).setTitle("День недели")
                    .setItems(days.toTypedArray()) { _,i -> editDay(i) }
                    .show().styleDialog()
            })
        }
        card {
            caption("Шаг блинов",17,Palette.text,true)
            caption("Для округления веса",14,Palette.muted,false,0,4,0,12)
            val choices=row().apply { gap(6) }
            val small=compact || resources.configuration.fontScale>1.2f
            if(small) choices.orientation=LinearLayout.VERTICAL
            val step=db.setting("plate_step","2.5")
            listOf("0.5","1.25","2.5").forEach { value ->
                val selected=value==step
                val choice=button(value.replace('.',',')+" кг",
                    if(selected) Palette.lime else Palette.line,
                    if(selected) Palette.bg else Palette.text) {
                    db.setSetting("plate_step",value)
                    render()
                }.apply { isSelected=selected;textSize=15f }
                choices.addView(choice,if(small) LinearLayout.LayoutParams(-1,-2) else share())
            }
            addView(choices)
        }
        card {
            addView(android.widget.Switch(this@MainActivity).apply {
                text="Вибрация после отдыха"
                textSize=16f
                minHeight=dp(48)
                switchPadding=dp(12)
                isChecked=db.setting("haptics","true")=="true"
                setOnCheckedChangeListener { _,enabled -> db.setSetting("haptics",enabled.toString()) }
            })
        }
    }
    private fun editDay(day:Int) {
        currentTab="week";selectedDay=day;render()
    }
    private val typeNames=listOf("С весом","Собственный вес","На время","Кардио · время","Кардио · дистанция")
    private val typeIds=listOf("weight","bodyweight","timed","cardio_time","cardio_distance")
    private fun exerciseForm(day:Int,existing:Exercise?) {
        val templates=listOf("Жим лёжа","Приседания","Становая тяга","Тяга верхнего блока","Подтягивания","Планка","Бег","Велосипед")
        val base=existing ?: Exercise(0,day,"Жим лёжа","weight",3,8,10.0,30,1.0,90,5.0,"weight")
        var title=base.name
        var type=base.type
        var rest=base.rest
        var percent=base.progress
        val rows=db.targets(base).toMutableList()
        val panel=column()
        panel.caption(weekdays[day]+" · каждую неделю",14,Palette.muted)
        panel.caption("Упражнение",15,Palette.text,true,0,8)
        val name=quiet("$title   ▾"){}
        lateinit var selectType:(Int)->Unit
        name.setOnClickListener {
            AlertDialog.Builder(this).setTitle("Упражнение").setItems((templates+"Своё название").toTypedArray()){_,n->
                if(n<templates.size) {
                    title=templates[n];name.text="$title   ▾"
                    if(existing==null) {
                        val index=when(n){4->1;5->2;6,7->3;else->0}
                        selectType(index)
                    }
                } else {
                    val input=EditText(this).apply { hint="Название";setSingleLine();if(existing!=null)setText(title) }
                    AlertDialog.Builder(this).setView(input).setPositiveButton("Готово"){_,_->
                        input.text.toString().trim().takeIf { it.isNotEmpty() }?.let { title=it;name.text="$title   ▾" }
                    }.setNegativeButton("Отмена",null).show()
                }
            }.show().styleDialog()
        }
        panel.addView(name)
        val fields=column().apply { gap(12) }
        fun rebuild() {
            fields.removeAllViews()
            fields.stepper("Количество подходов",rows.size.toDouble(),1.0,1.0,max(100,rows.size).toDouble()) {
                val size=it.toInt()
                if(size!=rows.size) {
                    while(rows.size<size) rows.add(rows.last().copy(setIndex=rows.size+1))
                    while(rows.size>size) rows.removeAt(rows.lastIndex)
                    rebuild()
                }
            }
            if(rows.size>1 && type in listOf("weight","cardio_time","timed")) {
                val label=when(type) {
                    "weight" -> "+${plate.clean()} кг"
                    "timed" -> "+5 с"
                    else -> "+1 мин"
                }
                fields.addView(quiet("Лесенка · $label") {
                    val first=rows.first()
                    rows.indices.forEach { i ->
                        val r=rows[i]
                        rows[i]=if(type=="weight") r.copy(weight=first.weight+plate*i)
                            else r.copy(duration=first.duration+i*(if(type=="timed")5 else 1))
                    }
                    rebuild()
                })
            }
            rows.indices.forEach { i ->
                val group=column().apply {
                    background=shape(Palette.raised,Palette.line,20)
                    setPadding(dp(12),dp(12),dp(12),dp(14))
                    caption("Подход ${i+1}",17,Palette.lime,true)
                    parameters(type,rows[i]) { value -> rows[i]=value }
                }
                fields.addView(group)
            }
        }
        val kind=quiet(typeNames[typeIds.indexOf(type)]+"   ▾"){}
        selectType={ i ->
            type=typeIds[i];kind.text=typeNames[i]+"   ▾"
            rebuild()
        }
        kind.setOnClickListener {
            AlertDialog.Builder(this).setTitle("Тип нагрузки").setItems(typeNames.toTypedArray()){_,i->selectType(i)}.show()
        }
        panel.caption("Тип нагрузки",15,Palette.text,true,0,8)
        panel.addView(kind)
        panel.addView(fields)
        rebuild()
        panel.stepper("Отдых, с",rest.toDouble(),15.0,0.0){rest=it.toInt()}
        panel.stepper("Прогрессия, %",percent,0.5,0.5){percent=it}
        sheet(if(existing==null)"Новое упражнение" else "Изменить упражнение",panel,"Сохранить") {
            val metric=when(type){"weight"->"weight";"bodyweight"->"reps";"cardio_distance"->"distance";else->"duration"}
            db.savePlan(base.copy(name=title,type=type,rest=rest,progress=percent,progressMetric=metric),rows)
            render()
        }
    }
    private fun actionButton(label:String,color:Int,action:()->Unit):Button=button(label,color,Palette.bg,action).apply{minHeight=dp(56);textSize=17f;typeface=Typeface.create("sans-serif-medium",0)}
    private fun button(label:String,color:Int,textColor:Int,action:()->Unit):Button=Button(this).apply{text=label;setTextColor(textColor);textSize=16f;isAllCaps=false;gravity=Gravity.CENTER;minHeight=dp(48);minWidth=dp(44);background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33AAAAAA),shape(color,color,24),null);setPadding(dp(8),0,dp(8),0);setOnClickListener{action()} }
    private fun text(value:String,size:Int,color:Int,bold:Boolean=false,l:Int=0,t:Int=0,r:Int=0,b:Int=0):TextView=TextView(this).apply{text=value;textSize=size.toFloat();setTextColor(color);if(bold)typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL);setPadding(dp(l),dp(t),dp(r),dp(b));includeFontPadding=true}
    private fun LinearLayout.caption(value:String,size:Int,color:Int,bold:Boolean=false,l:Int=0,t:Int=0,r:Int=0,b:Int=0) {
        addView(this@MainActivity.text(value,size,color,bold,l,t,r,b))
    }
    private fun card(content:LinearLayout.()->Unit) {
        body.addView(column().apply {
            gap(8)
            setPadding(dp(14),dp(14),dp(14),dp(14))
            background=shape(Palette.surface,Palette.surface,24)
            content()
        })
    }
    private fun shape(color:Int,stroke:Int,radius:Int):GradientDrawable=GradientDrawable().apply{setColor(color);setCornerRadius(dp(radius).toFloat());if(stroke!=color)setStroke(dp(1),stroke)}
    private fun typeColor(type:String)=when(type){"weight","bodyweight"->Palette.lime;"timed"->Palette.amber;else->Palette.blue}
    private fun exerciseSummary(e:Exercise):String {
        val rows=db.targets(e)
        if(e.type=="weight" && rows.map { it.reps }.distinct().size==1 && rows.map { it.weight }.distinct().size>1) {
            return rows.joinToString(" → ") { it.weight.clean() }+" кг · по ${e.reps} повт."
        }
        val goals=rows.map { loggedSummary(e,actual(e.type,it)) }
        return if(goals.distinct().size==1) "${e.sets} × ${goals.first()}" else goals.joinToString("  →  ")
    }
    private fun loggedSummary(e:Exercise,l:SetLog)=formatSet(e.type,l)
    private fun formatSet(kind:String,l:SetLog)=when(kind){
        "weight"->"${l.reps} повт. × ${l.weight.clean()} кг"
        "bodyweight"->"${l.reps} повт."
        "timed"->"${l.duration} с"
        "cardio_time"->"${l.duration/60} мин"
        "cardio_distance"->"${l.distance.clean()} км · ${l.duration/60} мин"
        else->"№${l.setIndex} · ${l.reps} × ${l.weight.clean()} кг · ${l.duration} с · ${l.distance.clean()} км"
    }
    private fun dp(value:Int)= (value*resources.displayMetrics.density).toInt()
    private fun Double.clean()=if(this%1.0==0.0)String.format(Locale.US,"%.0f",this) else String.format(Locale.US,"%.2f",this).trimEnd('0').trimEnd('.')
    private fun dateKey()=SimpleDateFormat("yyyy-MM-dd",Locale.US).format(Date())
    private fun weekdayIndex()=(Calendar.getInstance().get(Calendar.DAY_OF_WEEK)+5)%7
}

private fun AlertDialog.styleDialog() { window?.setBackgroundDrawable(GradientDrawable().apply{setColor(Palette.surface);setCornerRadius(24f)});window?.setGravity(Gravity.BOTTOM) }
