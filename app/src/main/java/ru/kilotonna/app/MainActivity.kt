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
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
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

private class TrainingDb(context: Context) : SQLiteOpenHelper(context, "kilotonna.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE exercises(id INTEGER PRIMARY KEY AUTOINCREMENT, day INTEGER NOT NULL, name TEXT NOT NULL, type TEXT NOT NULL, sets INTEGER NOT NULL, reps INTEGER NOT NULL, weight REAL NOT NULL, duration INTEGER NOT NULL, distance REAL NOT NULL, rest INTEGER NOT NULL, progress REAL NOT NULL, progress_metric TEXT NOT NULL, position INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE sessions(id INTEGER PRIMARY KEY AUTOINCREMENT, day INTEGER NOT NULL, started_at INTEGER NOT NULL, finished_at INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE set_logs(id INTEGER PRIMARY KEY AUTOINCREMENT, session_id INTEGER NOT NULL REFERENCES sessions(id) ON DELETE CASCADE, exercise_id INTEGER NOT NULL REFERENCES exercises(id) ON DELETE CASCADE, set_index INTEGER NOT NULL, reps INTEGER NOT NULL, weight REAL NOT NULL, duration INTEGER NOT NULL, distance REAL NOT NULL, logged_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE settings(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        db.execSQL("CREATE INDEX idx_exercises_day ON exercises(day, position)")
        db.execSQL("CREATE INDEX idx_logs_session ON set_logs(session_id, exercise_id, set_index)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun seed(day: Int) {
        if (allExercises().isNotEmpty()) return
        saveExercise(Exercise(0, day, "Жим лёжа", "weight", 4, 8, 60.0, 0, 0.0, 90, 5.0, "weight"))
        saveExercise(Exercise(0, day, "Тяга верхнего блока", "weight", 3, 10, 45.0, 0, 0.0, 75, 5.0, "weight"))
        saveExercise(Exercise(0, day, "Планка", "timed", 3, 0, 0.0, 45, 0.0, 45, 5.0, "duration"))
    }
    fun allExercises(): List<Exercise> = queryExercises(null)
    fun exercises(day: Int): List<Exercise> = queryExercises(day)
    private fun queryExercises(day: Int?): List<Exercise> {
        val result = mutableListOf<Exercise>()
        val c = readableDatabase.query("exercises", null, if(day == null) null else "day=?", if(day == null) null else arrayOf(day.toString()), null, null, "position,id")
        c.use { while (it.moveToNext()) result.add(Exercise(it.getLong(it.getColumnIndexOrThrow("id")), it.getInt(it.getColumnIndexOrThrow("day")), it.getString(it.getColumnIndexOrThrow("name")), it.getString(it.getColumnIndexOrThrow("type")), it.getInt(it.getColumnIndexOrThrow("sets")), it.getInt(it.getColumnIndexOrThrow("reps")), it.getDouble(it.getColumnIndexOrThrow("weight")), it.getInt(it.getColumnIndexOrThrow("duration")), it.getDouble(it.getColumnIndexOrThrow("distance")), it.getInt(it.getColumnIndexOrThrow("rest")), it.getDouble(it.getColumnIndexOrThrow("progress")), it.getString(it.getColumnIndexOrThrow("progress_metric")))) }
        return result
    }
    fun saveExercise(e: Exercise): Long {
        val v = ContentValues().apply { put("day",e.day);put("name",e.name);put("type",e.type);put("sets",e.sets);put("reps",e.reps);put("weight",e.weight);put("duration",e.duration);put("distance",e.distance);put("rest",e.rest);put("progress",e.progress);put("progress_metric",e.progressMetric) }
        if(e.id == 0L) { v.put("position", exercises(e.day).size); return writableDatabase.insert("exercises", null, v) }
        writableDatabase.update("exercises", v, "id=?", arrayOf(e.id.toString())); return e.id
    }
    fun deleteExercise(id: Long) { writableDatabase.delete("exercises", "id=?", arrayOf(id.toString())) }
    fun startSession(day: Int): Long {
        val today = SimpleDateFormat("yyyy-MM-dd",Locale.US).format(Date())
        val c = readableDatabase.rawQuery("SELECT s.id FROM sessions s WHERE s.day=? AND s.finished_at=0 AND date(s.started_at/1000,'unixepoch','localtime')=? ORDER BY s.id DESC LIMIT 1", arrayOf(day.toString(), today))
        c.use { if(it.moveToFirst()) return it.getLong(0) }
        return writableDatabase.insert("sessions", null, ContentValues().apply { put("day",day);put("started_at",System.currentTimeMillis()) })
    }
    fun activeSession(day: Int): Long? {
        val c = readableDatabase.rawQuery("SELECT id FROM sessions WHERE day=? AND finished_at=0 ORDER BY id DESC LIMIT 1", arrayOf(day.toString()))
        c.use { return if(it.moveToFirst()) it.getLong(0) else null }
    }
    fun logs(sessionId: Long, exerciseId: Long): List<SetLog> {
        val out=mutableListOf<SetLog>(); val c=readableDatabase.rawQuery("SELECT set_index,reps,weight,duration,distance FROM set_logs WHERE session_id=? AND exercise_id=? ORDER BY set_index", arrayOf(sessionId.toString(), exerciseId.toString()))
        c.use { while(it.moveToNext()) out.add(SetLog(it.getInt(0),it.getInt(1),it.getDouble(2),it.getInt(3),it.getDouble(4))) }; return out
    }
    fun record(session: Long, exercise: Long, set: Int, reps: Int, weight: Double, duration: Int, distance: Double) {
        writableDatabase.insert("set_logs",null,ContentValues().apply { put("session_id",session);put("exercise_id",exercise);put("set_index",set);put("reps",reps);put("weight",weight);put("duration",duration);put("distance",distance);put("logged_at",System.currentTimeMillis()) })
    }
    fun undoLast(session: Long, exercise: Long) { writableDatabase.delete("set_logs", "id=(SELECT id FROM set_logs WHERE session_id=? AND exercise_id=? ORDER BY set_index DESC LIMIT 1)", arrayOf(session.toString(),exercise.toString())) }
    fun finish(session: Long) { writableDatabase.update("sessions", ContentValues().apply { put("finished_at",System.currentTimeMillis()) }, "id=?", arrayOf(session.toString())) }
    fun history(): List<Session> {
        val out=mutableListOf<Session>(); val c=readableDatabase.rawQuery("SELECT id,day,started_at,finished_at FROM sessions ORDER BY started_at DESC LIMIT 40",null)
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
    private var timerView: TextView?=null
    private val days=listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс")
    private val timerTick=object:Runnable {
        override fun run() {
            updateTimer()
            if(timerEnd()>0 && db.setting("timer_fired","0")!="1") handler.postDelayed(this,500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) { setTheme(R.style.AppTheme);super.onCreate(savedInstanceState); window.statusBarColor=Palette.bg;window.navigationBarColor=Palette.bg;window.decorView.systemUiVisibility=0
        db=TrainingDb(this); selectedDay=(savedInstanceState?.getInt("day") ?: intent.getIntExtra("day",weekdayIndex())).coerceIn(0,6)
        selectedSession=savedInstanceState?.getLong("session")?.takeIf { it>0 }
        currentTab=savedInstanceState?.getString("tab") ?: "week"
        focusId=savedInstanceState?.getLong("focus") ?: 0L
        db.seed(selectedDay); buildShell(); render() }
    override fun onSaveInstanceState(outState:Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("session",selectedSession ?: 0L)
        outState.putLong("focus",focusId)
        outState.putString("tab",currentTab)
        outState.putInt("day",selectedDay)
    }
    override fun onResume() { super.onResume(); if(::db.isInitialized && timerEnd()>0L && timerEnd()<=System.currentTimeMillis() && db.setting("timer_fired","0")!="1") { vibrate();db.setSetting("timer_fired","1") }; handler.removeCallbacks(timerTick);handler.post(timerTick) }
    override fun onPause() { handler.removeCallbacks(timerTick); super.onPause() }
    override fun onDestroy() { handler.removeCallbacks(timerTick);db.close();super.onDestroy() }

    private fun buildShell() {
        root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setBackgroundColor(Palette.bg);fitsSystemWindows=true }
        setContentView(root)
    }
    private var focusId = 0L
    private var summary: String? = null
    private var ring: Dial? = null
    private val compact get() = resources.configuration.screenWidthDp < 340

    private inner class Dial(val portions: List<Pair<Int,Int>>, val rest: Boolean) : View(this@MainActivity) {
        var remaining=1f
        private val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
        }
        override fun onDraw(canvas: android.graphics.Canvas) {
            val r = minOf(width,height)*.5f
            canvas.translate(width/2f,height/2f)
            pen.strokeWidth = r*.14f
            val a = r*.91f
            val bounds = android.graphics.RectF(-a,-a,a,a)
            val total = portions.sumOf { it.first.toDouble() }.coerceAtLeast(1.0)
            var angle = -90f
            portions.forEachIndexed { index, (count, done) ->
                val span = (360.0*count/total).toFloat()
                val gap = minOf(4f,span*.1f)
                pen.color = Palette.line
                canvas.drawArc(bounds,angle+gap/2,span-gap,false,pen)
                pen.color = if(rest) Palette.amber else tones[index%tones.size]
                canvas.drawArc(bounds,angle+gap/2,(span-gap)*(if(rest)remaining.coerceIn(0f,1f) else done.toFloat()/count),false,pen)
                angle += span
            }
            pen.strokeWidth = dp(1).toFloat()
            pen.color = Palette.muted
            repeat(60) {
                canvas.drawLine(0f,-r*.78f,0f,-r*(if(it%5==0) .7f else .75f),pen)
                canvas.rotate(6f)
            }
        }
    }
    private val tones = listOf(Palette.lime,Palette.blue,Palette.purple)
    private fun dial(parts:List<Pair<Int,Int>>, value:String, label:String, rest:Boolean=false) {
        val frame = android.widget.FrameLayout(this)
        val size = minOf(if(compact) 148 else 196, resources.configuration.screenWidthDp-40)
        ring = Dial(parts,rest).also { frame.addView(it) }
        val center = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER }
        val number = text(value,if(compact) 28 else 38,Palette.text,true).apply {
            fontFeatureSettings="tnum"
            if(Build.VERSION.SDK_INT>=26) setAutoSizeTextTypeUniformWithConfiguration(14,if(compact)28 else 38,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            gravity=Gravity.CENTER
            setSingleLine()
        }
        if(rest) timerView=number
        center.addView(number,dp(size*2/3),dp(size/4))
        center.addView(text(label,13,Palette.muted))
        frame.addView(center)
        body.addView(frame,LinearLayout.LayoutParams(dp(size),dp(size)).apply { gravity=Gravity.CENTER_HORIZONTAL;setMargins(0,dp(12),0,dp(16)) })
    }
    private fun row() = LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
    private fun share() = LinearLayout.LayoutParams(0,-2,1f)
    private fun quiet(label:String, action:()->Unit) = button(label,Palette.surface,Palette.text,action)
    private fun primary(label:String, action:()->Unit) {
        root.addView(actionButton(label,Palette.lime,action),LinearLayout.LayoutParams(-1,-2).apply {
            setMargins(dp(16),dp(8),dp(16),dp(8))
        })
    }
    private fun heading(label:String) { body.addView(text(label,if(compact)26 else 32,Palette.text,true,0,8,0,12)) }
    private fun render() {
        root.removeAllViews()
        timerView=null
        ring=null
        scroll=ScrollView(this).apply { isFillViewport=true }
        body=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(12),dp(16),dp(12)) }
        scroll.addView(body)
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        when(currentTab) {
            "history" -> { heading("История"); historyScreen() }
            "settings" -> { heading("Настройки"); settingsScreen() }
            else -> selectedSession?.let { workoutContent(it) } ?: home()
        }
        if(selectedSession==null) {
            val nav=row()
            listOf("week" to "План","history" to "История","settings" to "Настройки").forEach { (key,title) ->
                val selected=currentTab==key
                val symbol=when(key) {
                    "week" -> R.drawable.ic_plan
                    "history" -> R.drawable.ic_history
                    else -> R.drawable.ic_options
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
    private fun home() {
        val today=weekdayIndex()
        fun date(day:Int)=Calendar.getInstance().apply { add(Calendar.DATE,day-today) }.time
        val title=row()
        title.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_tanker)
            contentDescription="Танкер"
        },LinearLayout.LayoutParams(dp(36),dp(36)).apply { rightMargin=dp(8) })
        title.addView(text(if(selectedDay==today)"Сегодня" else days[selectedDay],if(compact)22 else 32,Palette.text,true),share())
        title.addView(text(SimpleDateFormat(if(compact)"d MMM" else "d MMMM",Locale("ru")).format(date(selectedDay)),15,Palette.muted))
        body.addView(title)
        val week=row()
        val strip=android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled=false;isFillViewport=true;addView(week) }
        days.forEachIndexed { i,d ->
            val selected=i==selectedDay
            val item=button("$d\n${SimpleDateFormat("d",Locale.US).format(date(i))}",if(selected)Palette.lime else Palette.bg,if(selected) Palette.bg else Palette.text) {
                selectedDay=i;render()
            }.apply { setPadding(0,dp(6),0,dp(6));isSelected=selected;setSingleLine(false);gravity=Gravity.CENTER }
            week.addView(item,LinearLayout.LayoutParams(dp(44),-2,1f))
            if(selected) strip.post { strip.scrollTo(max(0,item.left-(strip.width-item.width)/2),0) }
        }
        body.addView(strip,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(12) })
        val plan=db.exercises(selectedDay)
        if(plan.isEmpty()) {
            heading("День без плана")
            primary("Добавить упражнение"){ exerciseForm(selectedDay,null) }
            return
        }
        val active=db.activeSession(selectedDay)
        val parts=plan.map { it.sets to (active?.let { id -> db.logs(id,it.id).size } ?: it.sets).coerceAtMost(it.sets) }
        val total=parts.sumOf { it.first }
        dial(parts,if(active==null)"$total" else "${parts.sumOf { it.second }}/$total","подходов")
        val bar=row()
        bar.addView(text("Упражнения",20,Palette.text,true),share())
        bar.addView(button("Изменить",Palette.bg,Palette.lime){editDay(selectedDay)})
        body.addView(bar)
        card {
            plan.forEachIndexed { i,e ->
                val line=row()
                line.addView(View(this@MainActivity).apply { background=shape(tones[i%3],tones[i%3],3) },dp(6),dp(32))
                val labels=LinearLayout(this@MainActivity).apply { orientation=LinearLayout.VERTICAL }
                labels.addView(text(e.name,17,Palette.text,true,12,10))
                labels.addView(text(exerciseSummary(e),14,Palette.muted,false,12,2,0,10))
                line.addView(labels,share())
                line.addView(text("›",24,Palette.muted))
                line.setOnClickListener {
                    AlertDialog.Builder(this@MainActivity).setTitle(e.name).setItems(arrayOf("Изменить","Увеличить на ${e.progress.clean()}%")) { _,n ->
                        if(n==0) exerciseForm(selectedDay,e) else progress(e)
                    }.show().styleDialog()
                }
                addView(line)
            }
        }
        primary(if(active==null)"Начать тренировку" else "Продолжить тренировку") {
            focusId=0;renderWorkout(active ?: db.startSession(selectedDay))
        }
    }
    private fun renderWorkout(session:Long) { selectedSession=session;currentTab="week";render() }
    private fun workoutContent(session:Long) {
        val plan=db.exercises(selectedDay)
        val logs=plan.associate { it.id to db.logs(session,it.id) }
        val count=logs.values.sumOf { it.size }
        val next=plan.firstOrNull { logs.getValue(it.id).size<it.sets }
        if(timerEnd()>System.currentTimeMillis() && db.setting("timer_session","")=="$session")
            focusId=db.setting("timer_exercise","0").toLongOrNull() ?: focusId
        val e=plan.find { it.id==focusId } ?: next ?: plan.lastOrNull()
        val bar=row()
        bar.addView(button("‹  План",Palette.bg,Palette.lime){ selectedSession=null;render() },share())
        bar.addView(button("Завершить",Palette.bg,Palette.text){ finishWorkout(session,count,plan.sumOf { it.sets }) })
        body.addView(bar)
        if(e==null) return
        val entries=logs.getValue(e.id)
        val done=entries.size
        focusId=e.id
        val resting=timerEnd()>System.currentTimeMillis() && db.setting("timer_session","")=="$session"
        if(resting) {
            heading("Отдых")
            dial(listOf(1 to 1),"","осталось",true)
            val adjust=row()
            adjust.addView(quiet("−15 с"){adjustRest(-15)},share())
            adjust.addView(quiet("+15 с"){adjustRest(15)},share())
            body.addView(adjust)
            val upcoming=if(done<e.sets)e else next
            body.addView(text(upcoming?.let { "Дальше · ${it.name}" } ?: "Все подходы выполнены",17,Palette.text,true,0,20))
            primary("Пропустить отдых"){stopRest();render()}
            handler.removeCallbacks(timerTick);handler.post(timerTick)
        } else {
            body.addView(quiet("Упражнение ${plan.indexOf(e)+1} из ${plan.size}  ⌄"){
                AlertDialog.Builder(this).setItems(plan.map { it.name }.toTypedArray()){_,i->focusId=plan[i].id;render()}.show().styleDialog()
            })
            heading(e.name)
            dial(listOf(e.sets to minOf(done,e.sets)),"$done/${e.sets}","подходов")
            if(done<e.sets) {
                val goal=loggedSummary(e,SetLog(0,e.reps,e.weight,if(e.type.startsWith("cardio")) e.duration*60 else e.duration,e.distance))
                body.addView(quiet("$goal  ·  Изменить"){ logSet(e,session,done+1) })
                primary("Отметить подход ${done+1}") {
                    saveSet(e,session,done+1,e.reps,e.weight,if(e.type.startsWith("cardio")) e.duration*60 else e.duration,e.distance)
                }
            } else if(next!=null) primary("Следующее упражнение"){focusId=next.id;render()}
            else primary("Завершить тренировку"){finishWorkout(session,count,plan.sumOf { it.sets })}
            body.addView(button("Цель +${e.progress.clean()}%",Palette.bg,Palette.lime){progress(e)})
            entries.forEach { body.addView(text("${it.setIndex}   ${loggedSummary(e,it)}",15,Palette.muted,false,0,6)) }
        }
        if(done>0) body.addView(button("Отменить подход",Palette.bg,Palette.muted){
            db.undoLast(session,e.id);stopRest();render()
        })
    }
    private fun saveSet(e:Exercise,session:Long,set:Int,reps:Int,weight:Double,duration:Int,distance:Double) {
        db.record(session,e.id,set,reps,weight,duration,distance)
        focusId=e.id
        db.setSetting("timer_exercise",e.id.toString())
        db.setSetting("timer_session","$session")
        startRest(e)
        renderWorkout(session)
    }
    private fun stopRest() {
        db.setSetting("timer_end","0")
        handler.removeCallbacks(timerTick)
    }
    private fun finishWorkout(id:Long,count:Int,total:Int) {
        AlertDialog.Builder(this).setTitle("Завершить тренировку?").setMessage("Подходы · $count из $total")
            .setNegativeButton("Вернуться",null).setPositiveButton("Завершить"){_,_->
                stopRest();db.finish(id);selectedSession=null;focusId=0
                summary="Выполнено подходов · $count из $total"
                currentTab="history";render()
            }.show().styleDialog()
    }
    override fun onBackPressed() {
        if(selectedSession!=null || currentTab!="week") {
            selectedSession=null;currentTab="week";summary=null;render()
        } else super.onBackPressed()
    }

    private fun logSet(e:Exercise,session:Long,set:Int) {
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(8),dp(18),0)}
        val inputs=mutableListOf<Pair<String,EditText>>()
        fun field(label:String,value:String,decimal:Boolean=false) { val edit=EditText(this).apply{setText(value);setTextColor(Palette.text);setHintTextColor(Palette.muted);hint=label;inputType=if(decimal) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_CLASS_NUMBER;setSingleLine(true)};box.addView(TextView(this).apply{text=label;textSize=12f;setTextColor(Palette.muted)});box.addView(edit);inputs.add(label to edit) }
        when(e.type){"weight"->{field("Повторы",e.reps.toString());field("Вес, кг",e.weight.clean(),true)};"bodyweight"->field("Повторы",e.reps.toString());"timed"->field("Время, сек",e.duration.toString());"cardio_time"->field("Время, мин",e.duration.toString());else->{field("Дистанция, км",e.distance.clean(),true);field("Время, мин",e.duration.toString())}}
        AlertDialog.Builder(this).setTitle("Подход $set · ${e.name}").setView(box).setNegativeButton("Отмена",null).setPositiveButton("Сохранить") { _,_->
            fun n(label:String,default:Double=0.0)=inputs.firstOrNull{it.first==label}?.second?.text?.toString()?.replace(',','.')?.toDoubleOrNull()?:default
            val reps=n("Повторы",e.reps.toDouble()).toInt();val weight=n("Вес, кг",e.weight);val duration=n("Время, сек",e.duration.toDouble()).toInt().let { if(e.type=="cardio_time"||e.type=="cardio_distance") (n("Время, мин",e.duration.toDouble())*60).toInt() else it };val distance=n("Дистанция, км",e.distance)
            saveSet(e,session,set,reps,weight,duration,distance)
        }.show().styleDialog()
    }
    private fun progress(e:Exercise) {
        val step=db.setting("plate_step","2.5").toDoubleOrNull()?:2.5
        val updated=when(e.type){"weight"-> e.copy(weight=max(e.weight+step,round((e.weight*(1+e.progress/100.0))/step)*step));"bodyweight"->e.copy(reps=max(e.reps+1,kotlin.math.ceil(e.reps*(1+e.progress/100.0)).toInt()));"timed"->e.copy(duration=e.duration+max(5,(e.duration*e.progress/100.0).toInt().coerceAtLeast(5)));"cardio_time"->e.copy(duration=e.duration+max(1,(e.duration*e.progress/100.0).toInt().coerceAtLeast(1)));else->e.copy(distance=e.distance+max(.05,e.distance*e.progress/100.0))}
        val old=when(e.type){"weight"->"${e.weight.clean()} кг";"bodyweight"->"${e.reps} повторов";"timed"->"${e.duration} сек";"cardio_time"->"${e.duration} мин";else->"${e.distance.clean()} км"}
        val next=when(e.type){"weight"->"${updated.weight.clean()} кг";"bodyweight"->"${updated.reps} повторов";"timed"->"${updated.duration} сек";"cardio_time"->"${updated.duration} мин";else->"${updated.distance.clean()} км"}
        AlertDialog.Builder(this).setTitle("Прогрессия · ${e.name}").setMessage("$old  →  $next\n\nСледующая цель будет сохранена в плане.").setNegativeButton("Отмена",null).setPositiveButton("Применить") { _,_->db.saveExercise(updated);render() }.show().styleDialog()
    }
    private fun startRest(e:Exercise) { if(e.rest<=0){stopRest();return}; db.setSetting("timer_length",e.rest.toString()); db.setSetting("timer_end",(System.currentTimeMillis()+e.rest*1000L).toString());db.setSetting("timer_fired","0") }
    private fun timerEnd()=db.setting("timer_end","0").toLongOrNull()?:0L
    private fun updateTimer() { val end=timerEnd();if(end<=0){timerView?.text="";return};val left=max(0L,(end-System.currentTimeMillis()+999)/1000);timerView?.text=String.format(Locale.US,"%02d:%02d",left/60,left%60);if(timerView!=null) {
            val length=db.setting("timer_length","1").toIntOrNull()?.coerceAtLeast(1) ?: 1
            if(left>0) {
                val dial=ring
                dial?.remaining=left.toFloat()/length
                dial?.invalidate()
            }
        }
        if(left==0L && db.setting("timer_fired","0")!="1"){vibrate();db.setSetting("timer_fired","1")};if(left==0L && timerView!=null){stopRest();render()} }
    private fun adjustRest(seconds:Int){db.setSetting("timer_length",max(1,(db.setting("timer_length","1").toInt()+seconds)).toString());db.setSetting("timer_end",(max(System.currentTimeMillis(),timerEnd())+seconds*1000L).toString());db.setSetting("timer_fired","0");render()}
    private fun vibrate(){if(db.setting("haptics","true")=="true"){val v=getSystemService(VIBRATOR_SERVICE) as Vibrator;if(Build.VERSION.SDK_INT>=26){v.vibrate(VibrationEffect.createOneShot(120,VibrationEffect.DEFAULT_AMPLITUDE))}else{@Suppress("DEPRECATION") v.vibrate(120)}}}

    private fun historyScreen() {
        summary?.let { body.addView(text(it,17,Palette.lime,true,0,0,0,16)) }
        val sessions=db.history()
        if(sessions.isEmpty()){card{caption("Тренировок ещё нет",16,Palette.text,true);caption("Завершённые занятия появятся здесь.",13,Palette.muted,false,0,5,0,0)};return}
        sessions.forEach { s ->
            val date=SimpleDateFormat("d MMM · HH:mm",Locale("ru")).format(Date(s.startedAt))
            val count=db.readableDatabase.rawQuery("SELECT COUNT(*) FROM set_logs WHERE session_id=?",arrayOf(s.id.toString())).use {
                it.moveToFirst()
                it.getInt(0)
            }
            card { caption("${days[s.day]} · $date",15,Palette.text,true);caption("Подходы · $count · ${if(s.finishedAt>0) "Время · "+String.format(Locale.US,"%02d:%02d",(s.finishedAt-s.startedAt)/60000,(s.finishedAt-s.startedAt)/1000%60) else "Не завершено"}",12,if(s.finishedAt>0) Palette.blue else Palette.amber,false,0,5,0,0);if(s.finishedAt==0L)addView(actionButton("Продолжить",Palette.lime){selectedDay=s.day;renderWorkout(s.id)}) }
        }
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
            val choices=row()
            val small=compact || resources.configuration.fontScale>1.2f
            if(small) choices.orientation=LinearLayout.VERTICAL
            val step=db.setting("plate_step","2.5")
            listOf("0.5","1.25","2.5").forEach { value ->
                val selected=value==step
                val choice=button(value.replace('.',',')+" кг",
                    if(selected) Palette.lime else Palette.surface,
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
        val list=db.exercises(day)
        val options=list.map { it.name }+"Добавить упражнение"
        AlertDialog.Builder(this).setTitle("${days[day]} · План")
            .setItems(options.toTypedArray()) { _,which ->
                val e=list.getOrNull(which)
                if(e==null) exerciseForm(day,null)
                else AlertDialog.Builder(this).setTitle(e.name)
                    .setItems(arrayOf("Изменить","Удалить из плана")) { _,action ->
                        if(action==0) exerciseForm(day,e)
                        else AlertDialog.Builder(this).setTitle("Удалить «${e.name}»?")
                            .setNegativeButton("Отмена",null)
                            .setPositiveButton("Удалить") { _,_ -> db.deleteExercise(e.id);render();editDay(day) }
                            .show().styleDialog()
                    }.show().styleDialog()
            }.setNegativeButton("Готово",null).show().styleDialog()
    }
    private val typeNames=listOf("С весом","Собственный вес","На время","Кардио · время","Кардио · дистанция")
    private val typeIds=listOf("weight","bodyweight","timed","cardio_time","cardio_distance")
    private fun exerciseForm(day:Int,existing:Exercise?) {
        var type=existing?.type?:"weight"
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(4),dp(20),0)}
        val sc=ScrollView(this);val fields=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};sc.addView(fields);box.addView(sc,LinearLayout.LayoutParams(-1,-2))
        fun input(label:String,value:String,decimal:Boolean=false):EditText {fields.addView(TextView(this).apply{text=label;textSize=12f;setTextColor(Palette.muted);setPadding(0,dp(7),0,0)});return EditText(this).apply{setText(value);setTextColor(Palette.text);setHintTextColor(Palette.muted);inputType=InputType.TYPE_CLASS_NUMBER or (if(decimal)InputType.TYPE_NUMBER_FLAG_DECIMAL else 0);setSingleLine(true);fields.addView(this)} }
        val name=input("Название",existing?.name?:"").apply { inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES };fields.addView(TextView(this).apply{text="Тип упражнения";textSize=12f;setTextColor(Palette.muted);setPadding(0,dp(8),0,0)})
        lateinit var refresh:()->Unit;lateinit var typeButton:Button;typeButton=button(typeNames[typeIds.indexOf(type).coerceAtLeast(0)],Palette.raised,Palette.text){AlertDialog.Builder(this).setTitle("Тип нагрузки").setItems(typeNames.toTypedArray()){_,i->type=typeIds[i];typeButtonText(typeButton,typeNames[i]);refresh()}.show().styleDialog()};fields.addView(typeButton)
        val sets=input("Подходы",(existing?.sets?:3).toString());val reps=input("Повторы",(existing?.reps?:8).toString());val weight=input("Вес, кг",(existing?.weight?:20.0).clean(),true);val duration=input("Время, секунд для таймера / минут для кардио",(existing?.duration?:30).toString());val distance=input("Дистанция, км",(existing?.distance?:5.0).clean(),true);val rest=input("Отдых, секунд",(existing?.rest?:90).toString());val progress=input("Шаг прогрессии, %",(existing?.progress?:5.0).clean(),true)
        refresh = {
            fun show(field:EditText,visible:Boolean) {
                field.visibility=if(visible) View.VISIBLE else View.GONE
                fields.getChildAt(fields.indexOfChild(field)-1).visibility=field.visibility
            }
            show(weight,type=="weight")
            show(reps,type=="weight"||type=="bodyweight")
            show(duration,type=="timed"||type.startsWith("cardio"))
            show(distance,type=="cardio_distance")
            (fields.getChildAt(fields.indexOfChild(duration)-1) as TextView).text=if(type=="timed") "Время, с" else "Время, мин"
        }
        refresh()
        AlertDialog.Builder(this).setTitle(if(existing==null)"Новое упражнение" else "Изменить упражнение").setView(box).setNegativeButton("Отмена",null).setPositiveButton("Сохранить"){_,_->
            val title=name.text.toString().trim();if(title.isNotEmpty()){val metric=when(type){"weight"->"weight";"bodyweight"->"reps";"timed","cardio_time"->"duration";else->"distance"};db.saveExercise(Exercise(existing?.id?:0,day,title,type,(sets.text.toString().toIntOrNull()?:3).coerceAtLeast(1),(reps.text.toString().toIntOrNull()?:8).coerceAtLeast(1),weight.text.toString().replace(',','.').toDoubleOrNull()?:20.0,(duration.text.toString().toIntOrNull()?:30).coerceAtLeast(1),distance.text.toString().replace(',','.').toDoubleOrNull()?:5.0,(rest.text.toString().toIntOrNull()?:90).coerceAtLeast(0),(progress.text.toString().replace(',','.').toDoubleOrNull()?:5.0).coerceAtLeast(0.0),metric));render();editDay(day)}
        }.show().styleDialog()
    }
    private fun typeButtonText(button:Button,name:String){button.text=name}
    private fun actionButton(label:String,color:Int,action:()->Unit):Button=button(label,color,Palette.bg,action).apply{minHeight=dp(56);textSize=17f;typeface=Typeface.create("sans-serif-medium",0)}
    private fun button(label:String,color:Int,textColor:Int,action:()->Unit):Button=Button(this).apply{text=label;setTextColor(textColor);textSize=16f;isAllCaps=false;minHeight=dp(48);minWidth=dp(44);background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33AAAAAA),shape(color,color,24),null);setPadding(dp(8),0,dp(8),0);setOnClickListener{action()} }
    private fun text(value:String,size:Int,color:Int,bold:Boolean=false,l:Int=0,t:Int=0,r:Int=0,b:Int=0):TextView=TextView(this).apply{text=value;textSize=size.toFloat();setTextColor(color);if(bold)typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL);setPadding(dp(l),dp(t),dp(r),dp(b));includeFontPadding=true}
    private fun LinearLayout.caption(value:String,size:Int,color:Int,bold:Boolean=false,l:Int=0,t:Int=0,r:Int=0,b:Int=0) {
        addView(this@MainActivity.text(value,size,color,bold,l,t,r,b))
    }
    private fun card(content:LinearLayout.()->Unit) {val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(14),dp(14),dp(14),dp(14));background=shape(Palette.surface,Palette.surface,24);content()};val lp=LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)};body.addView(panel,lp)}
    private fun shape(color:Int,stroke:Int,radius:Int):GradientDrawable=GradientDrawable().apply{setColor(color);setCornerRadius(dp(radius).toFloat());if(stroke!=color)setStroke(dp(1),stroke)}
    private fun typeColor(type:String)=when(type){"weight","bodyweight"->Palette.lime;"timed"->Palette.amber;else->Palette.blue}
    private fun exerciseSummary(e:Exercise)=when(e.type){"weight"->"Силовое · ${e.sets} × ${e.reps} · ${e.weight.clean()} кг";"bodyweight"->"Собственный вес · ${e.sets} × ${e.reps}";"timed"->"На время · ${e.sets} × ${e.duration} сек";"cardio_time"->"Кардио · ${e.duration} мин";else->"Кардио · ${e.distance.clean()} км · ${e.duration} мин"}
    private fun loggedSummary(e:Exercise,l:SetLog)=when(e.type){"weight"->"${l.reps} повторов × ${l.weight.clean()} кг";"bodyweight"->"${l.reps} повторов";"timed"->"${l.duration} сек";"cardio_time"->"${l.duration/60} мин";else->"${l.distance.clean()} км · ${l.duration/60} мин"}
    private fun dp(value:Int)= (value*resources.displayMetrics.density).toInt()
    private fun Double.clean()=if(this%1.0==0.0)String.format(Locale.US,"%.0f",this) else String.format(Locale.US,"%.2f",this).trimEnd('0').trimEnd('.')
    private fun dateKey()=SimpleDateFormat("yyyy-MM-dd",Locale.US).format(Date())
    private fun weekdayIndex()=(Calendar.getInstance().get(Calendar.DAY_OF_WEEK)+5)%7
}

private fun AlertDialog.styleDialog() { window?.setBackgroundDrawable(GradientDrawable().apply{setColor(Palette.surface);setCornerRadius(24f)});window?.setGravity(Gravity.BOTTOM) }
