package ru.daliar26.berezhnydialog

import android.content.Context
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

internal data class Msg(val id:String,val author:String,val text:String,val time:Long,val memberId:String="")
internal data class Report(val summary:String,val topic:String,val patterns:List<String>,val needs:List<String>,val steps:List<String>)
private enum class Page { CHAT, REPORT, SETTINGS }
private val green=Color(0xFF315D50)
private val muted=Color(0xFF68746E)

class MainActivity:ComponentActivity(){
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{MainApp()}}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun MainApp(){
 val ctx= LocalContext.current
 val prefs=remember{ctx.getSharedPreferences("dialog",Context.MODE_PRIVATE)}
 var apiUrl by remember{mutableStateOf(prefs.getString("api_url","")?:"")}
 var inviteInput by remember{mutableStateOf("")}
 var remoteStatus by remember{mutableStateOf("Удалённая беседа не подключена")}
 var remoteBusy by remember{mutableStateOf(false)}
 var remoteSession by remember{mutableStateOf(RemoteSessionStore.load(prefs))}
 val scope=rememberCoroutineScope()
 val messages=remember{mutableStateListOf<Msg>().apply{addAll(load(ctx))}}
 var first by remember{mutableStateOf(prefs.getString("name1","Участник 1")?:"Участник 1")}
 var second by remember{mutableStateOf(prefs.getString("name2","Участник 2")?:"Участник 2")}
 var speaker by remember{mutableStateOf(first)}
 var draft by remember{mutableStateOf("")}
 var prepared by remember{mutableStateOf(false)}
 var page by remember{mutableStateOf(Page.CHAT)}
 var suggestion by remember{mutableStateOf<String?>(null)}
 var report by remember{mutableStateOf<Report?>(null)}
 var editing by remember{mutableStateOf<Msg?>(null)}
 var editText by remember{mutableStateOf("")}
 var clearConfirm by remember{mutableStateOf(false)}
 var aiReady by remember{mutableStateOf(LocalModelInstaller.isInstalled(ctx))}
 var aiBusy by remember{mutableStateOf(false)}
 var aiProgress by remember{mutableStateOf(0)}
 var aiStatus by remember{mutableStateOf("")}
 var aiReport by remember{mutableStateOf("")}
 fun save(){persist(ctx,messages)}
 LaunchedEffect(remoteSession?.roomId){
  var active=remoteSession
  if(active!=null){
   if(active.role=="host"&&active.baseUrl.startsWith("http://")){
    try{
     val address=withContext(Dispatchers.IO){LocalRoomServer.start(ctx)}
     active=active.copy(baseUrl=address);remoteSession=active;RemoteSessionStore.save(prefs,active)
     apiUrl=address;prefs.edit().putString("api_url",address).apply()
     remoteStatus="Локальный сервер готов для второго телефона"
    }catch(e:Exception){remoteStatus=e.message?:"Не удалось восстановить локальный сервер"}
   }
   while(true){
    try{
     val serverMessages=withContext(Dispatchers.IO){RemoteApi.loadMessages(active)}
     messages.clear()
     messages.addAll(serverMessages.map{Msg(it.id,it.author,it.body,it.createdAt,it.memberId)})
     save();remoteStatus="Связь активна · синхронизация включена"
    }catch(e:Exception){remoteStatus=e.message?:"Нет связи с сервером"}
    delay(3000)
   }
  }
 }
 MaterialTheme(colorScheme=lightColorScheme(primary=green,secondary=Color(0xFFB77D62),background=Color(0xFFF6F5F0),surface=Color.White)){
  Scaffold(containerColor=Color(0xFFF6F5F0),
   topBar={Column(Modifier.padding(horizontal=20.dp,vertical=14.dp)){
    Text("Бережный диалог",fontSize=25.sp,fontWeight=FontWeight.Bold,color=green)
    Text("Пространство, где важно услышать друг друга",fontSize=13.sp,color=muted)
   }},
   bottomBar={NavigationBar(containerColor=Color.White){
    NavigationBarItem(page==Page.CHAT,{page=Page.CHAT},icon={Text("◌")},label={Text("Диалог")})
    NavigationBarItem(page==Page.REPORT,{report=RuleEngine.analyze(messages.map{it.author to it.text});page=Page.REPORT},icon={Text("⌁")},label={Text("Итоги")})
    NavigationBarItem(page==Page.SETTINGS,{page=Page.SETTINGS},icon={Text("⚙")},label={Text("Настройки")})
   }}
  ){ pad ->
   when(page){
    Page.CHAT -> Column(Modifier.fillMaxSize().padding(pad).padding(horizontal=16.dp)){
     if(remoteSession==null){
      Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
       Text("Говорит:",fontSize=13.sp,color=muted)
       FilterChip(speaker==first,{speaker=first;prepared=false;suggestion=null},label={Text(first,maxLines=1)})
       FilterChip(speaker==second,{speaker=second;prepared=false;suggestion=null},label={Text(second,maxLines=1)})
      }
     }else{
      Text("Вы пишете как ${remoteSession?.displayName}",fontSize=13.sp,color=muted)
     }
     LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(9.dp),contentPadding=PaddingValues(vertical=12.dp)){
      if(messages.isEmpty())item{
       Card(colors=CardDefaults.cardColors(containerColor=Color(0xFFE9EFEA))){
        Column(Modifier.padding(18.dp)){
         Text("Начните с важного",color=green,fontWeight=FontWeight.SemiBold)
         Text("Каждый участник может записать свою мысль, проверить формулировку и сам решить, добавлять ли её в диалог.",Modifier.padding(top=6.dp),fontSize=14.sp)
        }
       }
      }
      items(messages,key={it.id}){m->
       Column(Modifier.fillMaxWidth(),horizontalAlignment=if(m.author==(remoteSession?.displayName?:speaker))Alignment.End else Alignment.Start){
        Text(m.author,color=muted,fontSize=11.sp,modifier=Modifier.padding(horizontal=5.dp))
        Card(colors=CardDefaults.cardColors(containerColor=if(m.author==(remoteSession?.displayName?:speaker))Color(0xFFE2EEE8) else Color.White),shape=RoundedCornerShape(16.dp),modifier=Modifier.widthIn(max=340.dp)){
         Column(Modifier.padding(12.dp)){
          Text(m.text,fontSize=15.sp,color=Color(0xFF26332F))
          Row(verticalAlignment=Alignment.CenterVertically){
           Text(SimpleDateFormat("dd.MM · HH:mm",Locale.getDefault()).format(Date(m.time)),color=muted,fontSize=10.sp,modifier=Modifier.weight(1f))
           if(remoteSession==null || m.memberId==remoteSession?.memberId){
            TextButton(onClick={editing=m;editText=m.text},contentPadding=PaddingValues(horizontal=4.dp)){Text("Изменить",fontSize=11.sp)}
            TextButton(onClick={
             val active=remoteSession
             if(active==null){messages.remove(m);save();report=null}
             else scope.launch{try{withContext(Dispatchers.IO){RemoteApi.deleteMessage(active,m.id)};messages.remove(m);save();report=null}catch(e:Exception){remoteStatus=e.message?:"Не удалось удалить сообщение"}}
            },contentPadding=PaddingValues(horizontal=4.dp)){Text("Удалить",fontSize=11.sp,color=Color(0xFF9B5147))}
           }
          }
         }
        }
       }
      }
     }
     suggestion?.let{s->
      Card(Modifier.fillMaxWidth().padding(bottom=8.dp),colors=CardDefaults.cardColors(containerColor=Color(0xFFE8EFEA))){
       Column(Modifier.padding(12.dp)){
        Text("Вариант формулировки",fontWeight=FontWeight.SemiBold,color=green)
        Text(s,Modifier.padding(top=6.dp))
        Text("Проверьте, что смысл и ваши чувства сохранены.",fontSize=12.sp,color=muted)
        Row{
         TextButton(onClick={draft=s;suggestion=null;prepared=true}){Text("Подтвердить вариант")}
         TextButton(onClick={suggestion=null}){Text("Отклонить")}
        }
       }
      }
     }
     OutlinedTextField(draft,{draft=it.take(5000);suggestion=null;prepared=false},Modifier.fillMaxWidth(),placeholder={Text("Что вы хотите сказать?")},minLines=2,maxLines=5)
     Text(draft.length.toString()+"/5000",Modifier.align(Alignment.End),color=muted,fontSize=11.sp)
     Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
      OutlinedButton(onClick={
      if(draft.isNotBlank()){
       if(aiReady)scope.launch{
        aiBusy=true;aiStatus="Локальная модель готовит вариант…"
        try{suggestion=LocalAi.rewrite(ctx,draft);aiStatus="Вариант создан на этом телефоне. Проверьте смысл перед отправкой."}
        catch(e:Exception){suggestion=RuleEngine.rewrite(draft);aiStatus="ИИ временно недоступен: ${e.message?: "ошибка модели"}. Показан запасной вариант."}
        finally{aiBusy=false}
       }else{suggestion=RuleEngine.rewrite(draft);aiStatus="Для генеративного варианта загрузите модель в настройках."}
      }
     },enabled=!aiBusy,modifier=Modifier.weight(1f)){Text(if(aiBusy)"ИИ работает…" else if(aiReady)"Смягчить с ИИ" else "Смягчить")}
      OutlinedButton(onClick={if(draft.isNotBlank()){report=RuleEngine.analyze(listOf(speaker to draft));page=Page.REPORT}},Modifier.weight(1f)){Text("Проверить тон")}
     }
     if(aiStatus.isNotBlank())Text(aiStatus,color=muted,fontSize=11.sp,modifier=Modifier.padding(top=4.dp))
     Text(if(prepared)"Формулировка подтверждена" else "Сначала подготовьте и подтвердите текст",color=muted,fontSize=11.sp,modifier=Modifier.padding(top=5.dp))
     Button(onClick={
      if(draft.isNotBlank()&&prepared){
       val textToSend=draft.trim();val active=remoteSession
       if(active==null){messages.add(Msg(UUID.randomUUID().toString(),speaker,textToSend,System.currentTimeMillis()));save();draft="";suggestion=null;prepared=false;report=null}
       else scope.launch{remoteBusy=true;try{val sent=withContext(Dispatchers.IO){RemoteApi.sendMessage(active,textToSend)};messages.add(Msg(sent.id,sent.author,sent.body,sent.createdAt,sent.memberId));save();draft="";suggestion=null;prepared=false;report=null;remoteStatus="Сообщение отправлено"}catch(e:Exception){remoteStatus=e.message?:"Не удалось отправить сообщение"}finally{remoteBusy=false}}
      }
     },enabled=draft.isNotBlank()&&prepared&&!remoteBusy,modifier=Modifier.fillMaxWidth().padding(top=7.dp,bottom=8.dp)){Text(if(remoteBusy)"Подождите…" else "Добавить в диалог")}
    }
    Page.REPORT -> {
     val r=report?:RuleEngine.analyze(messages.map{it.author to it.text})
     LazyColumn(Modifier.fillMaxSize().padding(pad).padding(horizontal=18.dp),verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(vertical=16.dp)){
      item{Text("Итоги разговора",fontSize=22.sp,fontWeight=FontWeight.Bold,color=green);Text(messages.size.toString()+" сообщений · обработка на устройстве",color=muted,fontSize=12.sp)}
      item{ReportCard("Общая картина",r.summary)}
      item{
       Card(colors=CardDefaults.cardColors(containerColor=Color.White)){
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
         Text("Генеративный ИИ на устройстве",color=green,fontWeight=FontWeight.SemiBold,fontSize=15.sp)
         if(aiReport.isNotBlank())Text(aiReport,color=Color(0xFF26332F),fontSize=14.sp)
         else Text(if(aiReady)"Модель загружена. Анализ будет выполнен на телефоне." else "Загрузите модель в настройках, чтобы получить генеративный разбор без API и облака.",color=muted,fontSize=13.sp)
         Button(enabled=aiReady&&!aiBusy&&messages.isNotEmpty(),onClick={
          scope.launch{
           aiBusy=true;aiStatus="Выполняется локальный анализ…"
           try{
            val transcript=messages.takeLast(20).joinToString("\\n"){ "${it.author}: ${it.text}" }
            aiReport=LocalAi.analyze(ctx,transcript)
            aiStatus="Анализ завершён на этом телефоне."
           }catch(e:Exception){aiStatus="Ошибка локальной модели: ${e.message?: "неизвестная ошибка"}"}
           finally{aiBusy=false}
          }
         },modifier=Modifier.fillMaxWidth()){Text(if(aiBusy)"Анализируем…" else "Проанализировать переписку")}
         if(aiStatus.isNotBlank())Text(aiStatus,color=muted,fontSize=11.sp)
        }
       }
      }
      item{
       ReportCard("Словарные маркеры", "Дополнительно доступны простые правила для поиска отдельных обобщений и резких выражений. Они не заменяют генеративную модель и не устанавливают чувства, мотивы или виновность участников.")
      }
      item{ReportCard("Что заметно в формулировках",r.patterns.ifEmpty{listOf("Недостаточно данных для наблюдений по тексту.")}.joinToString("\n\n"))}
      item{ReportCard("Возможная тема конфликта",r.topic)}
      item{ReportCard("Возможные потребности",r.needs.joinToString("\n\n"))}
      item{ReportCard("Что можно попробовать",r.steps.joinToString("\n\n"))}
      item{Text("Это не диагноз и не определение виноватого. Алгоритм видит только слова и может ошибаться. Оставьте только те выводы, которые действительно подходят участникам.",color=muted,fontSize=12.sp,modifier=Modifier.padding(bottom=18.dp))}
     }
    }
    Page.SETTINGS -> Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(13.dp)){
     Text("Участники",fontSize=20.sp,fontWeight=FontWeight.SemiBold,color=green)
     OutlinedTextField(first,{first=it.take(30)},Modifier.fillMaxWidth(),label={Text("Имя участника 1")},singleLine=true)
     OutlinedTextField(second,{second=it.take(30)},Modifier.fillMaxWidth(),label={Text("Имя участника 2")},singleLine=true)
     Button(onClick={
      val old1=prefs.getString("name1","Участник 1")?:"Участник 1";val old2=prefs.getString("name2","Участник 2")?:"Участник 2"
      first=first.trim().ifBlank{"Участник 1"};second=second.trim().ifBlank{"Участник 2"}
      messages.indices.forEach{i->val m=messages[i];if(m.author==old1)messages[i]=m.copy(author=first);if(messages[i].author==old2)messages[i]=messages[i].copy(author=second)}
      prefs.edit().putString("name1",first).putString("name2",second).apply()
      if(speaker==old1||speaker=="Участник 1")speaker=first else if(speaker==old2||speaker=="Участник 2")speaker=second
      save();page=Page.CHAT
     },Modifier.fillMaxWidth()){Text("Сохранить имена")}
     Divider()
     Text("Удалённая беседа",fontSize=20.sp,fontWeight=FontWeight.SemiBold,color=green)
     Text("Два телефона подключаются к одной комнате. Код приглашения передавайте только второму участнику.",color=muted,fontSize=13.sp)
     OutlinedButton(onClick={
      try{val address=LocalRoomServer.start(ctx);apiUrl=address;prefs.edit().putString("api_url",address).apply();remoteStatus="Локальный сервер запущен. Не закрывайте приложение-хозяин."}
      catch(e:Exception){remoteStatus=e.message?:"Не удалось запустить локальный сервер"}
     },modifier=Modifier.fillMaxWidth()){Text(if(LocalRoomServer.isRunning())"Локальный сервер запущен" else "Запустить сервер на этом телефоне")}
     OutlinedTextField(apiUrl,{value->val normalized=value.take(240);apiUrl=normalized;prefs.edit().putString("api_url",normalized).apply()},Modifier.fillMaxWidth(),label={Text("Адрес телефона-хозяина в Wi-Fi")},singleLine=true,placeholder={Text("http://192.168.1.20:8765")})
     Text(remoteStatus,color=muted,fontSize=12.sp)
     Button(enabled=!remoteBusy&&(apiUrl.startsWith("https://")||apiUrl.startsWith("http://")),onClick={scope.launch{remoteBusy=true;try{val s=withContext(Dispatchers.IO){RemoteApi.createRoom(apiUrl,first)};remoteSession=s;RemoteSessionStore.save(prefs,s);inviteInput=s.inviteCode;remoteStatus="Комната создана. Передайте код второму участнику.";val loaded=withContext(Dispatchers.IO){RemoteApi.loadMessages(s)};messages.clear();messages.addAll(loaded.map{Msg(it.id,it.author,it.body,it.createdAt,it.memberId)});save()}catch(e:Exception){remoteStatus=e.message?:"Не удалось создать комнату"}finally{remoteBusy=false}}},modifier=Modifier.fillMaxWidth()){Text("Создать комнату и пригласить")}
     OutlinedTextField(inviteInput,{inviteInput=it.uppercase().filter{ch->ch.isLetterOrDigit()}.take(8)},Modifier.fillMaxWidth(),label={Text("Код приглашения")},singleLine=true)
     Button(enabled=!remoteBusy&&(apiUrl.startsWith("https://")||apiUrl.startsWith("http://"))&&inviteInput.length==8,onClick={scope.launch{remoteBusy=true;try{val s=withContext(Dispatchers.IO){RemoteApi.joinRoom(apiUrl,inviteInput,second)};remoteSession=s;RemoteSessionStore.save(prefs,s);remoteStatus="Вы подключились к общей беседе";val loaded=withContext(Dispatchers.IO){RemoteApi.loadMessages(s)};messages.clear();messages.addAll(loaded.map{Msg(it.id,it.author,it.body,it.createdAt,it.memberId)});save()}catch(e:Exception){remoteStatus=e.message?:"Не удалось подключиться"}finally{remoteBusy=false}}},modifier=Modifier.fillMaxWidth()){Text("Подключиться по коду")}
     if(remoteSession!=null){
      Text("Комната подключена · ${remoteSession?.displayName}",color=green,fontSize=13.sp)
      if(remoteSession?.inviteCode?.isNotBlank()==true){Text("Код приглашения: ${remoteSession?.inviteCode}",fontWeight=FontWeight.Bold,color=green)}
      if(!remoteSession?.inviteCode.isNullOrBlank()){
      OutlinedButton(onClick={val s=remoteSession!!;val send=Intent(Intent.ACTION_SEND).apply{type="text/plain";putExtra(Intent.EXTRA_SUBJECT,"Приглашение в Бережный диалог");putExtra(Intent.EXTRA_TEXT,"Бережный диалог\nСервер: ${s.baseUrl}\nКод комнаты: ${s.inviteCode}\nОткройте приложение на втором телефоне и введите адрес сервера и код.")};ctx.startActivity(Intent.createChooser(send,"Отправить приглашение"))},modifier=Modifier.fillMaxWidth()){Text("Поделиться приглашением")}
      }
      OutlinedButton(onClick={
        if(remoteSession?.role=="host") LocalRoomServer.resetRoom(ctx)
        RemoteSessionStore.clear(prefs);remoteSession=null
        remoteStatus="Удалённая беседа отключена"
       },modifier=Modifier.fillMaxWidth()){Text("Отключить комнату")}
     }
     Divider()
     Text("Локальная ИИ-модель",fontSize=20.sp,fontWeight=FontWeight.SemiBold,color=green)
     Text("Qwen2 0.5B Instruct · около 647 МБ. Скачивается один раз, затем работает без интернета и API-ключа. Переписка не отправляется во внешние сервисы. Нужны свободное место и достаточно оперативной памяти.",fontSize=13.sp,color=muted)
     Text(if(aiReady)"Модель загружена и готова к запуску." else "Модель ещё не установлена.",color=if(aiReady)green else muted,fontSize=13.sp)
     if(!aiReady&&aiBusy)Text("Загрузка модели: $aiProgress%",color=green,fontSize=13.sp)
     Button(enabled=!aiBusy,onClick={
      scope.launch{
       aiBusy=true;aiProgress=0;aiStatus="Подключение к хранилищу модели…"
       try{
        LocalModelInstaller.download(ctx){value->aiProgress=value}
        aiReady=true;aiStatus="Модель загружена. Инициализирую движок…"
        LocalAi.initialize(ctx)
        aiStatus="Локальная ИИ-модель готова. После загрузки интернет не нужен."
       }catch(e:Exception){aiStatus="Не удалось подготовить модель: ${e.message?: "ошибка загрузки"}"}
       finally{aiBusy=false}
      }
     },modifier=Modifier.fillMaxWidth()){Text(if(aiBusy)"Подождите…" else if(aiReady)"Проверить и запустить модель" else "Скачать модель (около 647 МБ)")}
     if(aiStatus.isNotBlank())Text(aiStatus,color=muted,fontSize=12.sp)
     Divider()
     Text("Без комнаты переписка остаётся только на этом устройстве. При подключении сообщения комнаты синхронизируются между двумя телефонами.",color=muted,fontSize=13.sp)
     OutlinedButton(onClick={
      val body=messages.joinToString("\n\n"){it.author+": "+it.text}
      val send=Intent(Intent.ACTION_SEND).apply{type="text/plain";putExtra(Intent.EXTRA_SUBJECT,"Бережный диалог");putExtra(Intent.EXTRA_TEXT,body)}
      ctx.startActivity(Intent.createChooser(send,"Поделиться диалогом"))
     },enabled=messages.isNotEmpty(),modifier=Modifier.fillMaxWidth()){Text("Экспортировать переписку")}
     OutlinedButton(onClick={clearConfirm=true},enabled=messages.isNotEmpty()&&remoteSession==null,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.outlinedButtonColors(contentColor=Color(0xFF9B5147))){Text(if(remoteSession==null)"Удалить всю историю" else "Удаление общей истории недоступно здесь") }
     Text("Анализ ориентировочный и не является психологической диагностикой.",color=muted,fontSize=12.sp)
    }
   }
  }
 }
 editing?.let{target->
  AlertDialog(onDismissRequest={editing=null},title={Text("Изменить сообщение")},text={OutlinedTextField(editText,{editText=it.take(5000)},minLines=3,maxLines=8)},
   confirmButton={TextButton(enabled=editText.isNotBlank(),onClick={val active=remoteSession;val newText=editText.trim();scope.launch{try{if(active!=null)withContext(Dispatchers.IO){RemoteApi.editMessage(active,target.id,newText)};val i=messages.indexOfFirst{it.id==target.id};if(i>=0)messages[i]=target.copy(text=newText);save();report=null;editing=null}catch(e:Exception){remoteStatus=e.message?:"Не удалось изменить сообщение"}}}){Text("Сохранить")}},
   dismissButton={TextButton(onClick={editing=null}){Text("Отмена")}})
 }
 if(clearConfirm)AlertDialog(onDismissRequest={clearConfirm=false},title={Text("Удалить историю?")},text={Text("Все сообщения будут удалены с этого устройства. Это действие нельзя отменить.")},
  confirmButton={TextButton(onClick={messages.clear();save();report=null;clearConfirm=false}){Text("Удалить")}},
  dismissButton={TextButton(onClick={clearConfirm=false}){Text("Оставить")}})
}

@Composable private fun ReportCard(title:String,body:String){
 Card(colors=CardDefaults.cardColors(containerColor=Color.White)){Column(Modifier.padding(16.dp)){
  Text(title,color=green,fontWeight=FontWeight.SemiBold,fontSize=15.sp)
  Text(body,color=Color(0xFF26332F),fontSize=14.sp,modifier=Modifier.padding(top=8.dp))
 }}
}

internal object RuleEngine{
 private val replacements=listOf(
  Regex("(?i)\\bты всегда\\b") to "у меня часто возникает ощущение, что",
  Regex("(?i)\\bты никогда\\b") to "мне не хватает ситуаций, когда ты",
  Regex("(?i)\\bуспокойся\\b") to "давай попробуем немного замедлиться",
  Regex("(?i)\\bзаткнись\\b") to "мне нужна пауза, чтобы спокойно продолжить",
  Regex("(?i)\\bты должен\\b") to "мне было бы важно, если бы ты смог",
  Regex("(?i)\\bты должна\\b") to "мне было бы важно, если бы ты смогла",
  Regex("(?i)\\bэто твоя вина\\b") to "мне тяжело из-за того, как сложилась ситуация",
  Regex("(?i)\\bсам виноват\\b") to "мне важно разобраться, что произошло",
  Regex("(?i)\\bиз-за тебя\\b") to "из-за того, как сложилась ситуация",
  Regex("(?i)\\bты меня не слушаешь\\b") to "мне важно почувствовать, что меня услышали",
  Regex("(?i)\\bтебе плевать\\b") to "я сейчас чувствую недостаток внимания",
  Regex("(?i)\\bты опять\\b") to "я замечаю, что эта ситуация повторяется, и"
 )
 fun rewrite(input:String):String{
  var s=input.trim()
  replacements.forEach{(pattern,replacement)->s=pattern.replace(s,replacement)}
  s=s.replace(Regex("!{2,}"),"!").replace(Regex("\\?{2,}"),"?")
   .replace(Regex("[ \\t]{2,}")," ")
  return if(s.isBlank()) input.trim() else s.replaceFirstChar{it.uppercase()}
 }
 fun analyze(messages:List<Pair<String,String>>):Report{
  if(messages.isEmpty())return Report("Пока нет сообщений для анализа.","Тема не определена.",emptyList(),listOf("Добавьте реплики участников."),listOf("Начните с описания конкретной ситуации."))
  val normalized=messages.map{it.first to it.second.lowercase()}
  val text=normalized.joinToString(" "){it.second}
  val patterns=mutableListOf<String>()
  val needs=mutableListOf<String>()
  val steps=mutableListOf<String>()
  val markers=listOf(
   "обобщения" to listOf("всегда","никогда","все","никто","постоянно"),
   "обвинения" to listOf("твоя вина","из-за тебя","ты виноват","ты виновата","сам виноват"),
   "резкие выражения" to listOf("заткнись","ненавижу","идиот","бесполез","отстань"),
   "категоричные выводы о намерениях" to listOf("тебе плевать","ты специально","тебе всё равно")
  )
  markers.forEach{(label,words)->
   val found=words.filter{word->text.contains(word)}
   if(found.isNotEmpty()){
    patterns.add("Встречаются маркеры: "+label+" ("+found.distinct().joinToString(", ")+"). Они могут усиливать напряжение, но сами по себе не объясняют намерения человека.")
    steps.add("Замените маркер «"+label+"» конкретным наблюдением: что произошло, когда это было и как повлияло на вас.")
   }
  }
  val emotionGroups=listOf(
   "обида или разочарование" to listOf("обид","разочар"),
   "тревога или страх" to listOf("страш","боюсь","тревож","пережива"),
   "грусть" to listOf("груст","одинок","печаль"),
   "злость или раздражение" to listOf("злюсь","злит","раздраж","бесит"),
   "усталость" to listOf("устал","нет сил","измот")
  )
  emotionGroups.filter{(_,words)->words.any{text.contains(it)}}.forEach{(label,_)->
   needs.add("В тексте есть слова, связанные с переживанием: "+label+". Полезно уточнить, какая поддержка сейчас нужна.")
  }
  if(listOf("мне важно","мне нужно","хочу","мне хотелось бы","прошу").any{text.contains(it)}){
   needs.add("Есть попытка обозначить желание или потребность. Её можно сделать яснее через конкретное действие, которое может выполнить другой участник.")
  }
  if(listOf("спасибо","ценю","благодар").any{text.contains(it)}){
   patterns.add("Есть выражение признательности. Можно сохранить эту часть разговора и назвать, что именно было важно.")
  }
  if(patterns.isEmpty())patterns.add("По выбранным словарным маркерам явных обобщений, обвинений или резких выражений не найдено. Это не гарантирует, что разговор проходит легко.")
  if(needs.isEmpty())needs.add("Потребности нельзя надёжно определить автоматически. Попробуйте уточнить: «Что для меня сейчас важно и почему?»")
  if(steps.isEmpty())steps.add("По очереди перескажите, как каждый понял слова другого, и спросите, верно ли вы поняли.")
  steps.add("Сформулируйте одну небольшую просьбу: конкретную, выполнимую и без требования немедленно согласиться.")
  val topicRules=listOf(
   "общение и взаимное внимание" to listOf("разговор","перебива","слуша","сообщен","не отвеча"),
   "доверие и честность" to listOf("довер","обман","честн","скрыва"),
   "быт и обязанности" to listOf("убира","домашн","обязанност","помога","готов"),
   "время и совместные планы" to listOf("время","вниман","встреч","опозд","планы"),
   "личные границы" to listOf("границ","личное","пространств","контрол","свобод"),
   "поддержка" to listOf("поддерж","помощ","рядом","одиноч")
  )
  val topics=topicRules.filter{(_,words)->words.any{text.contains(it)}}.map{it.first}
  val topic=if(topics.isEmpty())"По словам пока нельзя уверенно выделить тему разногласия. Участники могут назвать её самостоятельно." else "В тексте встречаются темы: "+topics.joinToString(", ")+". Это тематические подсказки, а не установленная причина конфликта."
  normalized.groupBy{it.first}.forEach{(name,items)->
   val own=items.joinToString(" "){it.second}
   val ownLabels=markers.filter{(_,words)->words.any{own.contains(it)}}.map{it.first}
   if(ownLabels.isNotEmpty())patterns.add("В репликах «"+name+"» встречаются маркеры: "+ownLabels.joinToString(", ")+". Это наблюдение о формулировках, не оценка участника.")
  }
  val summary="Проанализировано "+messages.size+" сообщений. Выводы основаны только на словах и словарных признаках; контекст, интонация и намерения участников неизвестны."
  return Report(summary,topic,patterns.distinct(),needs.distinct(),steps.distinct())
 }
}

private fun load(ctx:Context):List<Msg> = DialogDatabase.load(ctx)
private fun persist(ctx:Context,messages:List<Msg>){
 DialogDatabase.save(ctx,messages)
}
