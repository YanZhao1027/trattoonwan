package it.frumorn.tratto.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.ink.geometry.MutableVec
import androidx.ink.strokes.Stroke
import it.frumorn.tratto.data.*
import it.frumorn.tratto.ink.Pennelli
import java.io.*
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.*
import kotlin.concurrent.thread
import kotlin.math.*

/** Only this editor can publish. No capture service or Android screen permissions. */
class Proiezione(private val f: FoglioView) {
    var status by mutableStateOf("")
        private set
    private var link:Link?=null
    private val ui=Handler(Looper.getMainLooper())
    private val context=f.context.applicationContext
    var fingerprint by mutableStateOf<String?>(null)
        private set
    fun approve() {
        link?.confirmation?.offer(true)
        fingerprint = null
        status = "正在验证"
    }
    fun start(host: String, pin: String) {
        stop()
        status="连接中"
        val l=Link()
        link=l
        thread(name="Tratto-link", isDaemon=true) { l.connect(host,pin) }
    }
    fun stop() {
        val l=link
        link=null
        fingerprint=null
        status=""
        l?.close()
    }
    fun draw() { link?.let { if (it.ready) it.view() } }
    fun begin(e:MotionEvent,i:Int,token:Any,pen:Penna,imp:ImpostazioniPenna) {
        val l=link ?: return
        if(!l.ready) return
        l.view()
        val p=f.documento?.pagine?.getOrNull(i) ?: return
        val id=l.tracked[p]?.id ?: return
        val k=++l.serial
        l.live=Live(id,k,token,pen,imp,f.tx,f.ty+f.cimaPagina(i)*f.scala,f.scala)
        l.byToken[token]=id to k
        l.sample(e,0)
    }
    fun move(e:MotionEvent){ link?.sample(e,1) }
    fun end(e:MotionEvent){ link?.sample(e,2) }
    fun cancel(){ link?.sample(null,3) }
    fun cursor(x:Float, y:Float, eraser:Boolean, tools:StatoStrumenti, density:Float) {
        val l=link ?: return
        if(!l.ready)return
        val kind=when {
            eraser -> 2
            tools.strumento==Strumento.PENNA -> 1
            tools.strumento==Strumento.TESTO -> 3
            else -> 4
        }
        val radius=when(kind){
            1 -> max(2f*density,tools.corrente.spessore*f.scala/2f)
            2 -> tools.raggioGomma*density
            3 -> max(8f*density,Impaginazione.ALTEZZA_MIN*f.scala)/2f
            else -> 5f*density
        }
        val color=when(kind){
            1 -> Pennelli.coloreEffettivo(tools.penna,tools.corrente.colore)
            2 -> Color.argb(200,90,90,100)
            else -> Color.rgb(101,70,243)
        }
        l.pointer(bytes(7){
            writeByte(kind);writeFloat(x);writeFloat(y);writeFloat(radius);writeFloat(density);writeInt(color)
        })
    }
    fun hideCursor(){
        val l=link ?: return
        if(l.ready)l.pointer(byteArrayOf(7,0))
    }
    fun commit(token:Any) {
        val l=link ?: return
        val (id,k)=l.byToken.remove(token) ?: return
        l.retired.getOrPut(id){mutableListOf()}.add(k)
    }
    private data class Live(val page:Int,val k:Int,val token:Any,val pen:Penna,val imp:ImpostazioniPenna,val tx:Float,val ty:Float,val s:Float)
    private data class Track(val id:Int,var revision:Int=-1,var loaded:Boolean=false,
                             var bg:Backdrop?=null,var old:Map<Long,Tratto> = emptyMap())
    private data class Backdrop(val page:Pagina,val objects:List<Oggetto>,val paper:Int,
                                val level:LivelloDocumento?,val index:Int)
    private data class Viewport(val id:Int,val x:Float,val y:Float,val s:Float,val h:Float,val paper:Int,val line:Int,val grid:Int,val pdf:Int)
    private fun bytes(type:Int,block:DataOutputStream.()->Unit):ByteArray {
        val b=ByteArrayOutputStream(96)
        DataOutputStream(b).apply { writeByte(type);block() }
        return b.toByteArray()
    }

    private inner class Link {
        val tracked=mutableMapOf<PaginaViva,Track>()
        var live:Live?=null
        val byToken=mutableMapOf<Any,Pair<Int,Int>>()
        val retired=mutableMapOf<Int,MutableList<Int>>()
        var serial=0
        private var pageSerial=0
        @Volatile var ready=false
        private var previous=emptyList<Viewport>()
        private var size=0L
        private val fast=ArrayBlockingQueue<ByteArray>(1024)
        private val bulk=ArrayBlockingQueue<ByteArray>(16)
        private val wake=Semaphore(0)
        private val running=AtomicBoolean(true)
        private val painter=ThreadPoolExecutor(1,1,1,TimeUnit.SECONDS,ArrayBlockingQueue(96),
            ThreadFactory { r->Thread(r,"Tratto-geometry").apply { isDaemon=true; priority=4 } })
        @Volatile private var socket:Socket?=null
        private var wifi:WifiManager.WifiLock?=null
        private val lag=ArrayDeque<Float>()
        private var announced=false
        @Volatile private var attachment:File?=null
        private val requested=AtomicBoolean(false)
        private fun announce(file:File,title:String){
            thread(name="Tratto-pdf-hash",isDaemon=true) {
                try {
                    if(!file.isFile)return@thread
                    val length=file.length()
                    require(length in 1..4294967296L)
                    val digest=java.security.MessageDigest.getInstance("SHA-256")
                    file.inputStream().buffered().use { input->
                        val buffer=ByteArray(131072)
                        while(running.get()){
                            val n=input.read(buffer)
                            if(n<0)break
                            digest.update(buffer,0,n)
                        }
                    }
                    if(!running.get())return@thread
                    attachment=file
                    send(bytes(9){
                        writeLong(length)
                        write(digest.digest())
                        write(title.take(96).toByteArray(Charsets.UTF_8))
                    })
                }catch(_:Exception){failure("PDF 无法读取或超过 4 GiB")}
            }
        }
        private fun sendFile(){
            check(requested.compareAndSet(false,true))
            val file=checkNotNull(attachment)
            thread(name="Tratto-pdf-upload",isDaemon=true) {
                try{
                    file.inputStream().buffered().use { input->
                        val buffer=ByteArray(16384)
                        while(running.get()){
                            val n=input.read(buffer)
                            if(n<0)break
                            enqueue(bytes(10){write(buffer,0,n)})
                        }
                    }
                    enqueue(byteArrayOf(11))
                }catch(_:Exception){failure("PDF 传输中断")}
            }
        }
        private fun enqueue(data:ByteArray){
            while(running.get()){
                if(bulk.offer(data,200,TimeUnit.MILLISECONDS)){
                    wake.release()
                    return
                }
            }
        }
        val confirmation = ArrayBlockingQueue<Boolean>(1)
        fun close() {
            if(!running.compareAndSet(true,false))return
            ready=false
            confirmation.offer(false)
            wake.release()
            painter.shutdownNow()
            thread(isDaemon=true) { runCatching { socket?.close() } }
        }
        private fun failure(reason:String) {
            if(!running.get())return
            close()
            ui.post {
                if(link===this) {
                    link=null;fingerprint=null;status=""
                    Toast.makeText(context,reason,Toast.LENGTH_LONG).show()
                }
            }
        }
        fun pointer(b:ByteArray)=send(b)
        private fun send(b:ByteArray){
            if(!running.get())return
            if(fast.offer(b))wake.release() else failure("连接过慢，请重新投影")
        }
        private fun chunks(b:ByteArray){
            require(b.size<=24*1024*1024)
            var i=0
            while(i<b.size && running.get()) {
                val n=min(8192,b.size-i)
                enqueue(bytes(8){writeBoolean(i+n==b.size);write(b,i,n)})
                i+=n
            }
        }
        private fun background(job:()->Unit){
            try {
                painter.execute { try { job() } catch (_:Exception){ failure("文档同步中断，请重新投影") } }
            } catch (_:RejectedExecutionException) { failure("文档更新过快，请重新投影") }
        }
        @SuppressLint("MissingPermission")
        @Suppress("DEPRECATION")
        fun connect(host:String, pin:String) {
            var reason="连接失败，请核对电脑地址、热点和防火墙设置"
            try {
                val address = requireNotNull(PeerTransport.address(host))
                val cm=context.getSystemService(ConnectivityManager::class.java)
                // A local hotspot may have no Internet and may not be the default network.
                val network=cm.allNetworks.firstOrNull { net ->
                    val caps=cm.getNetworkCapabilities(net)
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                    cm.getLinkProperties(net)?.routes?.any { !it.isDefaultRoute && it.matches(address) }==true
                }
                runCatching {
                    wifi=context.getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY,"Tratto:ink")
                    wifi?.acquire()
                }
                val raw = network?.socketFactory?.createSocket() ?: Socket(java.net.Proxy.NO_PROXY)
                socket=raw
                if(!running.get())return
                raw.tcpNoDelay=true
                raw.soTimeout=7000
                raw.connect(InetSocketAddress(address,PeerTransport.PORT),4000)
                reason="请在一分钟内核对指纹，确认电脑与平板时间正确"
                val tls=PeerTransport.pair(raw) { value ->
                    ui.post {
                        if (link===this && running.get()) {
                            status="等待确认"
                            fingerprint=value
                        }
                    }
                    confirmation.poll(65,TimeUnit.SECONDS)==true && running.get()
                }
                socket=tls
                tls.soTimeout=30000
                val input=DataInputStream(tls.inputStream)
                val output=DataOutputStream(BufferedOutputStream(tls.outputStream,16384))
                fun frame(b:ByteArray){output.writeInt(b.size);output.write(b);output.flush()}
                if(!running.get())return
                frame((PeerTransport.VERSION+pin).toByteArray(Charsets.US_ASCII))
                reason="配对失败，请核对电脑上的六位数字"
                check(input.readInt()==2 && input.readUnsignedShort()==0x4f4b)
                reason="投影已断开"
                if(!running.get())return
                ready=true
                ui.post { if(link===this) { status="投影中";f.invalidate() } }
                thread(name="Tratto-ack",isDaemon=true) {
                    try {
                        var count=0
                        while(running.get()){
                            val n=input.readInt()
                            val type=input.readUnsignedByte()
                            if(n==2 && type==9){
                                when(input.readUnsignedByte()){
                                    0 -> Unit
                                    1 -> sendFile()
                                    2 -> failure("电脑无法保存 PDF，请检查存储空间")
                                    else -> throw IOException()
                                }
                                continue
                            }
                            check(n==9 && type==5)
                            val sent=input.readLong()
                            lag.addLast((System.nanoTime()-sent)/1e6f)
                            if(lag.size>200)lag.removeFirst()
                            if(++count%10==0) {
                                val a=lag.sorted()
                                val median=a[a.size/2]
                                val p95=a[ceil(a.size*.95).toInt()-1]
                                send(bytes(6){writeFloat(median);writeFloat(p95);writeInt(a.size)})
                            }
                        }
                    }catch(_:Exception){failure("投影已断开")}
                }
                var next=0L
                while(running.get()){
                    val now=System.nanoTime()
                    if(now>=next) { frame(bytes(5){writeLong(System.nanoTime())});next=now+100_000_000L }
                    if(wake.tryAcquire((next-System.nanoTime()).coerceAtLeast(0),TimeUnit.NANOSECONDS)) {
                        val b=fast.poll() ?: bulk.poll() ?: continue
                        frame(b)
                    }
                }
            }catch(_:SSLException){failure("接收器身份验证失败或连接中断")}
            catch(_:Exception){failure(reason)}
            finally {
                runCatching {socket?.close()}
                runCatching {wifi?.let { if(it.isHeld)it.release() }}
            }
        }

        fun sample(e:MotionEvent?,action:Int){
            val l=live ?: return
            val n=if(e==null) 0 else e.historySize+1
            send(bytes(2){
                writeInt(l.page);writeInt(l.k);writeByte(action)
                writeInt(Pennelli.coloreEffettivo(l.pen,l.imp.colore));writeFloat(l.imp.spessore);writeByte(l.pen.ordinal)
                writeShort(n)
                if(e!=null)for(i in 0 until n){
                    val last=i==n-1
                    writeFloat(((if(last)e.x else e.getHistoricalX(i))-l.tx)/l.s)
                    writeFloat(((if(last)e.y else e.getHistoricalY(i))-l.ty)/l.s)
                    writeFloat(if(last)e.pressure else e.getHistoricalPressure(i))
                }
            })
            if(action==3)byToken.remove(l.token)
            if(action>=2)live=null
        }

        fun view() {
            if(!ready || f.width<=0 || f.height<=0)return
            val d=f.documento ?: return
            if(!announced) {
                announced=true
                if(f.pdf!=null || d.info.conPdf)announce(d.filePdf(),d.info.titolo)
            }
            val visible=f.pagineVisibili().toList()
            tracked.keys.retainAll(visible.map { d.pagine[it] }.toSet())
            val layout=visible.map { i->
                val p=d.pagine[i]
                val t=tracked.getOrPut(p){Track(++pageSerial)}
                Viewport(t.id,f.tx,f.ty+f.cimaPagina(i)*f.scala-f.tirata,f.scala,p.pagina.altezza,
                    f.colorePagina,f.coloreRighe,p.pagina.sfondo.ordinal,p.pagina.pdfPagina)
            }
            retired.keys.retainAll(layout.map { it.id }.toSet())
            val dims=(f.width.toLong() shl 32)+f.height
            if(previous!=layout || size!=dims) {
                size=dims;previous=layout
                send(bytes(1){
                    writeInt(f.width);writeInt(f.height);writeInt(layout.size)
                    for(v in layout) {
                        writeInt(v.id);writeFloat(v.x);writeFloat(v.y);writeFloat(v.s);writeFloat(v.h)
                        writeInt(v.paper);writeInt(v.line);writeByte(v.grid);writeInt(v.pdf)
                    }
                })
            }
            for(i in visible){
                val p=d.pagine[i]
                val t=tracked.getValue(p)
                val loaded=p.caricata
                val changed=t.revision!=p.versione || t.loaded!=loaded
                val oldBg=t.bg
                if(!changed && oldBg?.page==p.pagina &&
                    oldBg.paper==f.colorePagina && oldBg.level===f.livello && oldBg.index==i && retired.isEmpty()) continue
                val objects=if(loaded) synchronized(p){p.oggetti.toList()} else emptyList()
                val backdrop=Backdrop(p.pagina,objects,f.colorePagina,f.livello,i)
                if(changed || retired.isNotEmpty()){
                    val current=if(loaded) synchronized(p){p.tratti.associateBy { it.id }} else emptyMap()
                    val removed=(t.old.keys-current.keys).toList()
                    val added=current.values.filter { t.old[it.id]!==it }.map { it to synchronized(p){p.stroke(it)} }
                    val done=retired.remove(t.id).orEmpty()
                    t.old=current;t.revision=p.versione;t.loaded=loaded
                    if(removed.isNotEmpty() || added.isNotEmpty() || done.isNotEmpty())background {
                        chunks(bytes(3){
                            writeInt(t.id);writeInt(removed.size);writeInt(added.size);writeInt(done.size)
                            removed.forEach { writeLong(it) }; done.forEach { writeInt(it) }
                            for((tr,st) in added) outline(tr,st)
                        })
                    }
                }
                if(oldBg!=backdrop) {
                    t.bg=backdrop
                    if(oldBg!=null || objects.isNotEmpty() || backdrop.level!=null)
                        background { render(t.id,backdrop,d) }
                }
            }
        }

        private fun DataOutputStream.outline(tr:Tratto,st:Stroke?){
            writeLong(tr.id);writeInt(Pennelli.coloreEffettivo(tr.penna,tr.colore));writeByte(tr.penna.ordinal)
            val mesh=st?.shape
            if(mesh==null){writeInt(0);return}
            val p=MutableVec()
            writeInt((0 until mesh.getRenderGroupCount()).sumOf { mesh.getOutlineCount(it) })
            for(g in 0 until mesh.getRenderGroupCount()) for(j in 0 until mesh.getOutlineCount(g)){
                val n=mesh.getOutlineVertexCount(g,j)
                writeInt(n)
                for(k in 0 until n){
                    mesh.populateOutlinePosition(g,j,k,p)
                    writeFloat(p.x);writeFloat(p.y)
                }
            }
        }

        private fun render(id:Int,b:Backdrop,d:Documento) {
            val transparent=b.page.pdfPagina>=0
            if(b.objects.isEmpty() && b.level==null){chunks(bytes(4){writeInt(id)});return}
            val h=b.page.altezza.coerceAtLeast(1f)
            val scale=min(2.2f,min(5000f/h,sqrt(5_500_000f/(1000f*h))))
            val w=max(1,(1000*scale).roundToInt())
            val height=max(1,(h*scale).roundToInt())
            val bmp=Bitmap.createBitmap(w,height,Bitmap.Config.ARGB_8888)
            try {
                val c=Canvas(bmp)
                if(!transparent){
                    c.drawColor(b.paper)
                    if(b.level==null)Anteprima.disegnaModello(c,b.page.sfondo,scale,h)
                }
                c.scale(scale,scale)
                b.level?.let { if(b.index<it.pagine)it.disegna(c,b.index,scale) }
                Anteprima.disegnaOggetti(c,b.objects,w.toFloat()) {d.fileImmagine(it)}
                chunks(bytes(if(transparent)12 else 4){
                    writeInt(id)
                    check(bmp.compress(if(transparent)Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,93,this))
                })
            }finally{bmp.recycle()}
        }
    }
}
