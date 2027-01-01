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
    private val timerTick=object:Runnable { override fun run() { updateTimer(); if(timerEnd()>System.currentTimeMillis()) handler.postDelayed(this,1000) } }

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); window.statusBarColor=Palette.bg;window.navigationBarColor=Palette.bg;window.decorView.systemUiVisibility=0
        db=TrainingDb(this); selectedDay=intent.getIntExtra("day",weekdayIndex());db.seed(selectedDay); buildShell(); render() }
    override fun onResume() { super.onResume(); if(::db.isInitialized && timerEnd()>0L && timerEnd()<=System.currentTimeMillis() && db.setting("timer_fired","0")!="1") { vibrate();db.setSetting("timer_fired","1") }; handler.post(timerTick) }
    override fun onPause() { handler.removeCallbacks(timerTick); super.onPause() }
    override fun onDestroy() { handler.removeCallbacks(timerTick);db.close();super.onDestroy() }

    private fun buildShell() {
        root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setBackgroundColor(Palette.bg);fitsSystemWindows=true }
        setContentView(root)
    }
    private fun render() {
        root.removeAllViews(); timerView=null
        val header=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(10),dp(20),dp(12)) }
        val brand=TextView(this).apply { text="ТАНКЕР";textSize=13f;letterSpacing=.18f;setTextColor(Palette.muted);typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL) }
        header.addView(brand)
        val title=TextView(this).apply { text=when(currentTab){"week"->"Тренировка";"history"->"История";else->"Настройки"};textSize=27f;setTextColor(Palette.text);typeface=Typeface.create("sans-serif",Typeface.BOLD);setPadding(0,dp(7),0,0) }
        header.addView(title);root.addView(header)
        scroll=ScrollView(this).apply { isFillViewport=true;clipToPadding=false;setPadding(0,0,0,dp(8)) }
        body=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(4),dp(16),dp(8)) };scroll.addView(body);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        when(currentTab){"week"->if(selectedSession!=null) workoutContent(selectedSession!!) else home();"history"->historyScreen();else->settingsScreen()}
        val nav=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER;setPadding(dp(8),dp(5),dp(8),dp(7));background=shape(Palette.bg,Palette.line,0) }
        listOf(Triple("week","Неделя",Palette.lime),Triple("history","История",Palette.blue),Triple("settings","Настройки",Palette.purple)).forEach { (tab,label,color)->
            val b=button(label, if(currentTab==tab) color else Palette.muted,Palette.bg) { currentTab=tab;selectedSession=null;render() };nav.addView(b,LinearLayout.LayoutParams(0,dp(48),1f))
        };root.addView(nav)
    }
    private fun home() {
        val date=SimpleDateFormat("d MMMM",Locale("ru")).format(Date())
        text("${days[selectedDay]} · $date",17,Palette.text,true,0,0,0,12)
        val week=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER;setPadding(0,0,0,dp(13)) }
        days.forEachIndexed { index,d ->
            val label=TextView(this).apply { text="$d\n${if(index==weekdayIndex()) "•" else ""}";gravity=Gravity.CENTER;textSize=12f;setTextColor(if(index==selectedDay) Palette.bg else Palette.muted);minHeight=dp(48);background=shape(if(index==selectedDay) Palette.lime else Palette.surface, if(index==selectedDay) Palette.lime else Palette.line,10);setOnClickListener{selectedDay=index;render()} }
            val lp=LinearLayout.LayoutParams(0,dp(52),1f).apply { setMargins(dp(2),0,dp(2),0) };week.addView(label,lp)
        };body.addView(week)
        val exercises=db.exercises(selectedDay)
        if(exercises.isEmpty()) {
            card { text("План на день пока пуст",17,Palette.text,true);text("Добавь упражнения один раз — они сохранятся для этого дня недели.",13,Palette.muted,false,0,5,0,14);addView(actionButton("Настроить день",Palette.lime){currentTab="settings";render()}) }
        } else {
            val active=db.activeSession(selectedDay); val done=if(active==null) 0 else exercises.sumOf{db.logs(active,it.id).size}
            text(if(active==null) "План на день" else "Тренировка · $done подходов",14,Palette.muted,true,0,0,0,5)
            exercises.forEach { exerciseCard(it,active,false) }
            body.addView(actionButton(if(active==null) "Начать тренировку" else "Продолжить тренировку",Palette.lime) { renderWorkout(db.startSession(selectedDay)) })
        }
        val end=timerEnd();if(end>System.currentTimeMillis()) timerCard()
    }
    private fun renderWorkout(session:Long) { selectedSession=session;currentTab="week";render() }
    private fun exerciseCard(e:Exercise, session:Long?, active:Boolean) {
        card {
            val titleRow=LinearLayout(this@MainActivity).apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL }
            val titleBox=LinearLayout(this@MainActivity).apply { orientation=LinearLayout.VERTICAL }
            val name=TextView(this@MainActivity).apply { text=e.name;textSize=16f;setTextColor(Palette.text);typeface=Typeface.create("sans-serif-medium",0) };titleBox.addView(name)
            val description=TextView(this@MainActivity).apply { text=exerciseSummary(e);textSize=12f;setTextColor(typeColor(e.type));setPadding(0,dp(4),0,0) };titleBox.addView(description)
            titleRow.addView(titleBox,LinearLayout.LayoutParams(0,-2,1f))
            val up=button("+${e.progress.clean()}%",Palette.lime,Palette.bg){progress(e)};titleRow.addView(up,LinearLayout.LayoutParams(dp(64),dp(44)))
            addView(titleRow)
            val logs=if(session==null) emptyList() else db.logs(session,e.id)
            if(session!=null) {
                val done=logs.size
                text("Подходы ${minOf(done,e.sets)} / ${e.sets}",12,Palette.muted,false,0,9,0,0)
                logs.forEachIndexed { i,l -> text("${i+1}. ${loggedSummary(e,l)}",12,Palette.text,false,0,4,0,0) }
                val row=LinearLayout(this@MainActivity).apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL }
                if(done<e.sets) { val add=button("Отметить подход ${done+1}",Palette.lime,Palette.bg){logSet(e,session,done+1)};row.addView(add,LinearLayout.LayoutParams(0,dp(48),1f)) }
                if(done>0) { val undo=button("Отменить",Palette.muted,Palette.raised){db.undoLast(session,e.id);render()};val lp=LinearLayout.LayoutParams(dp(90),dp(44)).apply{leftMargin=dp(7)};row.addView(undo,lp) }
                addView(row)
            }
        }
    }
    private fun workoutContent(session:Long) {
        text("${days[selectedDay]} · активная тренировка",14,Palette.muted,false,0,0,0,10)
        db.exercises(selectedDay).forEach{exerciseCard(it,session,true)}
        body.addView(actionButton("Завершить тренировку",Palette.blue){db.finish(session);selectedSession=null;currentTab="history";render()})
        if(timerEnd()>System.currentTimeMillis()) timerCard()
    }
    private fun logSet(e:Exercise,session:Long,set:Int) {
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(8),dp(18),0)}
        val inputs=mutableListOf<Pair<String,EditText>>()
        fun field(label:String,value:String,decimal:Boolean=false) { val edit=EditText(this).apply{setText(value);setTextColor(Palette.text);setHintTextColor(Palette.muted);hint=label;inputType=if(decimal) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_CLASS_NUMBER;setSingleLine(true)};box.addView(TextView(this).apply{text=label;textSize=12f;setTextColor(Palette.muted)});box.addView(edit);inputs.add(label to edit) }
        when(e.type){"weight"->{field("Повторы",e.reps.toString());field("Вес, кг",e.weight.clean(),true)};"bodyweight"->field("Повторы",e.reps.toString());"timed"->field("Время, сек",e.duration.toString());"cardio_time"->field("Время, мин",e.duration.toString());else->{field("Дистанция, км",e.distance.clean(),true);field("Время, мин",e.duration.toString())}}
        AlertDialog.Builder(this).setTitle("Подход $set · ${e.name}").setView(box).setNegativeButton("Отмена",null).setPositiveButton("Сохранить") { _,_->
            fun n(label:String,default:Double=0.0)=inputs.firstOrNull{it.first==label}?.second?.text?.toString()?.toDoubleOrNull()?:default
            val reps=n("Повторы",e.reps.toDouble()).toInt();val weight=n("Вес, кг",e.weight);val duration=n("Время, сек",e.duration.toDouble()).toInt().let { if(e.type=="cardio_time"||e.type=="cardio_distance") (n("Время, мин",e.duration.toDouble())*60).toInt() else it };val distance=n("Дистанция, км",e.distance)
            db.record(session,e.id,set,reps,weight,duration,distance);startRest(e);renderWorkout(session)
        }.show().styleDialog()
    }
    private fun progress(e:Exercise) {
        val step=db.setting("plate_step","2.5").toDoubleOrNull()?:2.5
        val updated=when(e.type){"weight"-> e.copy(weight=max(e.weight+step,round((e.weight*(1+e.progress/100.0))/step)*step));"bodyweight"->e.copy(reps=max(e.reps+1,kotlin.math.ceil(e.reps*(1+e.progress/100.0)).toInt()));"timed"->e.copy(duration=e.duration+max(5,(e.duration*e.progress/100.0).toInt().coerceAtLeast(5)));"cardio_time"->e.copy(duration=e.duration+max(1,(e.duration*e.progress/100.0/60.0).toInt().coerceAtLeast(1)));else->e.copy(distance=e.distance+max(.05,e.distance*e.progress/100.0))}
        val old=when(e.type){"weight"->"${e.weight.clean()} кг";"bodyweight"->"${e.reps} повторов";"timed"->"${e.duration} сек";"cardio_time"->"${e.duration} мин";else->"${e.distance.clean()} км"}
        val next=when(e.type){"weight"->"${updated.weight.clean()} кг";"bodyweight"->"${updated.reps} повторов";"timed"->"${updated.duration} сек";"cardio_time"->"${updated.duration} мин";else->"${updated.distance.clean()} км"}
        AlertDialog.Builder(this).setTitle("Прогрессия · ${e.name}").setMessage("$old  →  $next\n\nСледующая цель будет сохранена в плане.").setNegativeButton("Отмена",null).setPositiveButton("Применить") { _,_->db.saveExercise(updated);render() }.show().styleDialog()
    }
    private fun startRest(e:Exercise) { db.setSetting("timer_end",(System.currentTimeMillis()+e.rest*1000L).toString());db.setSetting("timer_fired","0") }
    private fun timerEnd()=db.setting("timer_end","0").toLongOrNull()?:0L
    private fun timerCard() {
        card {
            text("ОТДЫХ",11,Palette.amber,true)
            timerView=TextView(this@MainActivity).apply{textSize=32f;setTextColor(Palette.amber);typeface=Typeface.create("sans-serif-medium",0);fontFeatureSettings="tnum"};addView(timerView)
            val row=LinearLayout(this@MainActivity).apply{orientation=LinearLayout.HORIZONTAL}
            row.addView(button("−15 сек",Palette.muted,Palette.raised){adjustRest(-15)},LinearLayout.LayoutParams(0,dp(44),1f));row.addView(button("+15 сек",Palette.amber,Palette.raised){adjustRest(15)},LinearLayout.LayoutParams(0,dp(44),1f));row.addView(button("Пропустить",Palette.text,Palette.raised){db.setSetting("timer_end","0");render()},LinearLayout.LayoutParams(0,dp(44),1f));addView(row)
            updateTimer()
        }
        handler.removeCallbacks(timerTick);handler.post(timerTick)
    }
    private fun updateTimer() { val end=timerEnd();if(end<=0){timerView?.text="";return};val left=max(0L,(end-System.currentTimeMillis()+999)/1000);timerView?.text=String.format(Locale.US,"%02d:%02d",left/60,left%60);if(left==0L && db.setting("timer_fired","0")!="1"){vibrate();db.setSetting("timer_fired","1")} }
    private fun adjustRest(seconds:Int){db.setSetting("timer_end",(max(System.currentTimeMillis(),timerEnd())+seconds*1000L).toString());db.setSetting("timer_fired","0");render()}
    private fun vibrate(){if(db.setting("haptics","true")=="true"){val v=getSystemService(VIBRATOR_SERVICE) as Vibrator;if(Build.VERSION.SDK_INT>=26){v.vibrate(VibrationEffect.createOneShot(120,VibrationEffect.DEFAULT_AMPLITUDE))}else{@Suppress("DEPRECATION") v.vibrate(120)}}}

    private fun historyScreen() {
        val sessions=db.history()
        if(sessions.isEmpty()){card{text("Тренировок ещё нет",16,Palette.text,true);text("Завершённые занятия появятся здесь.",13,Palette.muted,false,0,5,0,0)};return}
        sessions.forEach { s ->
            val date=SimpleDateFormat("d MMM · HH:mm",Locale("ru")).format(Date(s.startedAt));val ex=db.exercises(s.day);val count=ex.sumOf{db.logs(s.id,it.id).size}
            card { text("${days[s.day]} · $date",15,Palette.text,true);text("$count подходов · ${if(s.finishedAt>0) "Завершено" else "Не завершено"}",12,if(s.finishedAt>0) Palette.blue else Palette.amber,false,0,5,0,0);if(s.finishedAt==0L)addView(actionButton("Продолжить",Palette.lime){selectedDay=s.day;renderWorkout(s.id)}) }
        }
    }
    private fun settingsScreen() {
        card {
            text("План недели",16,Palette.text,true);text("Настраивается отдельно для каждого дня",12,Palette.muted,false,0,4,0,10)
            days.forEachIndexed { i,d -> val row=LinearLayout(this@MainActivity).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL};val n=TextView(this@MainActivity).apply{text=d;textSize=13f;setTextColor(Palette.text)};row.addView(n,LinearLayout.LayoutParams(0,dp(46),1f));row.addView(button("${db.exercises(i).size} · Изменить",Palette.lime,Palette.raised){editDay(i)},LinearLayout.LayoutParams(dp(132),dp(44)));addView(row) }
        }
        card { text("Шаг блинов",16,Palette.text,true);text("Округление +5% для веса",12,Palette.muted,false,0,4,0,8);val row=LinearLayout(this@MainActivity).apply{orientation=LinearLayout.HORIZONTAL};listOf("0.5","1.25","2.5").forEach{step->row.addView(button("${step.replace('.',',')} кг",if(db.setting("plate_step","2.5")==step)Palette.lime else Palette.text,Palette.raised){db.setSetting("plate_step",step);render()},LinearLayout.LayoutParams(0,dp(44),1f))};addView(row) }
        card { text("Тактильный сигнал",16,Palette.text,true);text(if(db.setting("haptics","true")=="true") "Вибрация включена" else "Вибрация выключена",12,Palette.muted,false,0,4,0,8);addView(actionButton("Переключить",Palette.purple){db.setSetting("haptics",if(db.setting("haptics","true")=="true")"false" else "true");render()}) }
    }
    private fun editDay(day:Int) {
        val list=db.exercises(day)
        val options=(list.map{"${it.name}  ·  Изменить"}+list.map{"Удалить · ${it.name}"}+listOf("Добавить упражнение")).toTypedArray()
        AlertDialog.Builder(this).setTitle("${days[day]} · План").setItems(options){_,which->when{which<list.size->exerciseForm(day,list[which]);which<list.size*2->{db.deleteExercise(list[which-list.size].id);editDay(day)};else->exerciseForm(day,null)}}.setNegativeButton("Закрыть"){_,_->render()}.show().styleDialog()
    }
    private val typeNames=listOf("С весом","Собственный вес","На время","Кардио · время","Кардио · дистанция")
    private val typeIds=listOf("weight","bodyweight","timed","cardio_time","cardio_distance")
    private fun exerciseForm(day:Int,existing:Exercise?) {
        var type=existing?.type?:"weight"
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(4),dp(20),0)}
        val sc=ScrollView(this);val fields=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};sc.addView(fields);box.addView(sc,LinearLayout.LayoutParams(-1,dp(440)))
        fun input(label:String,value:String,decimal:Boolean=false):EditText {fields.addView(TextView(this).apply{text=label;textSize=12f;setTextColor(Palette.muted);setPadding(0,dp(7),0,0)});return EditText(this).apply{setText(value);setTextColor(Palette.text);setHintTextColor(Palette.muted);inputType=InputType.TYPE_CLASS_NUMBER or (if(decimal)InputType.TYPE_NUMBER_FLAG_DECIMAL else 0);setSingleLine(true);fields.addView(this)} }
        val name=input("Название",existing?.name?:"");fields.addView(TextView(this).apply{text="Тип упражнения";textSize=12f;setTextColor(Palette.muted);setPadding(0,dp(8),0,0)})
        lateinit var typeButton:Button;typeButton=button(typeNames[typeIds.indexOf(type).coerceAtLeast(0)],Palette.blue,Palette.raised){AlertDialog.Builder(this).setTitle("Тип нагрузки").setItems(typeNames.toTypedArray()){_,i->type=typeIds[i];typeButtonText(typeButton,typeNames[i])}.show().styleDialog()};fields.addView(typeButton)
        val sets=input("Подходы",(existing?.sets?:3).toString());val reps=input("Повторы",(existing?.reps?:8).toString());val weight=input("Вес, кг",(existing?.weight?:20.0).clean(),true);val duration=input("Время, секунд для таймера / минут для кардио",(existing?.duration?:30).toString());val distance=input("Дистанция, км",(existing?.distance?:5.0).clean(),true);val rest=input("Отдых, секунд",(existing?.rest?:90).toString());val progress=input("Шаг прогрессии, %",(existing?.progress?:5.0).clean(),true)
        AlertDialog.Builder(this).setTitle(if(existing==null)"Новое упражнение" else "Изменить упражнение").setView(box).setNegativeButton("Отмена",null).setPositiveButton("Сохранить"){_,_->
            val title=name.text.toString().trim();if(title.isNotEmpty()){val metric=when(type){"weight"->"weight";"bodyweight"->"reps";"timed","cardio_time"->"duration";else->"distance"};db.saveExercise(Exercise(existing?.id?:0,day,title,type,(sets.text.toString().toIntOrNull()?:3).coerceAtLeast(1),(reps.text.toString().toIntOrNull()?:8).coerceAtLeast(1),weight.text.toString().toDoubleOrNull()?:20.0,(duration.text.toString().toIntOrNull()?:30).coerceAtLeast(1),distance.text.toString().toDoubleOrNull()?:5.0,(rest.text.toString().toIntOrNull()?:90).coerceAtLeast(0),(progress.text.toString().toDoubleOrNull()?:5.0).coerceAtLeast(0.0),metric));editDay(day)}
        }.show().styleDialog()
    }
    private fun typeButtonText(button:Button,name:String){button.text=name}
    private fun actionButton(label:String,color:Int,action:()->Unit):Button=button(label,color,if(color==Palette.lime)Palette.bg else Palette.bg,action).apply{minHeight=dp(48)}
    private fun button(label:String,color:Int,textColor:Int,action:()->Unit):Button=Button(this).apply{text=label;setTextColor(textColor);textSize=13f;isAllCaps=false;minHeight=dp(44);minWidth=dp(44);background=shape(color, if(color==Palette.lime)color else Palette.line,10);setPadding(dp(8),0,dp(8),0);setOnClickListener{action()} }
    private fun text(value:String,size:Int,color:Int,bold:Boolean=false,l:Int=0,t:Int=0,r:Int=0,b:Int=0):TextView=TextView(this).apply{text=value;textSize=size.toFloat();setTextColor(color);if(bold)typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL);setPadding(dp(l),dp(t),dp(r),dp(b));includeFontPadding=true}
    private fun card(content:LinearLayout.()->Unit) {val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(14),dp(14),dp(14),dp(14));background=shape(Palette.surface,Palette.line,14);content()};val lp=LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)};body.addView(panel,lp)}
    private fun shape(color:Int,stroke:Int,radius:Int):GradientDrawable=GradientDrawable().apply{setColor(color);setCornerRadius(dp(radius).toFloat());if(stroke!=color)setStroke(dp(1),stroke)}
    private fun typeColor(type:String)=when(type){"weight","bodyweight"->Palette.lime;"timed"->Palette.amber;else->Palette.blue}
    private fun exerciseSummary(e:Exercise)=when(e.type){"weight"->"Силовое · ${e.sets} × ${e.reps} · ${e.weight.clean()} кг";"bodyweight"->"Собственный вес · ${e.sets} × ${e.reps}";"timed"->"На время · ${e.sets} × ${e.duration} сек";"cardio_time"->"Кардио · ${e.duration} мин";else->"Кардио · ${e.distance.clean()} км · ${e.duration} мин"}
    private fun loggedSummary(e:Exercise,l:SetLog)=when(e.type){"weight"->"${l.reps} повторов × ${l.weight.clean()} кг";"bodyweight"->"${l.reps} повторов";"timed"->"${l.duration} сек";"cardio_time"->"${l.duration/60} мин";else->"${l.distance.clean()} км · ${l.duration/60} мин"}
    private fun dp(value:Int)= (value*resources.displayMetrics.density).toInt()
    private fun Double.clean()=if(this%1.0==0.0)String.format(Locale.US,"%.0f",this) else String.format(Locale.US,"%.2f",this).trimEnd('0').trimEnd('.')
    private fun dateKey()=SimpleDateFormat("yyyy-MM-dd",Locale.US).format(Date())
    private fun weekdayIndex()=(Calendar.getInstance().get(Calendar.DAY_OF_WEEK)+5)%7
}

private fun AlertDialog.styleDialog() { window?.setBackgroundDrawable(GradientDrawable().apply{setColor(Palette.surface);setCornerRadius(24f)});window?.decorView?.setBackgroundColor(Palette.surface) }
