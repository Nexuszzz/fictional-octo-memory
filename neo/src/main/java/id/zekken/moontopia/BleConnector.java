package id.zekken.moontopia;

import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.os.Build;
import id.zekken.moontopia.core.BleCredentials;
import id.zekken.moontopia.core.BleTransferPolicy;
import id.zekken.moontopia.core.BleRegistration;
import id.zekken.moontopia.core.Duml;
import id.zekken.moontopia.core.NeoWire;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;

/**
 * User-selected BLE setup (GATT 0xFFF0 / 0xFFF4 / 0xFFF5).
 * Bounded MTU policy, serialized CCCD setup and paced FFF5 writes.
 * 07/46 interpretations remain subject to physical Neo trace validation.
 */
@SuppressWarnings("deprecation")
public final class BleConnector {
    public interface Listener {void status(String text);void devices(JSONArray list);void credentials(String ssid,String password);}
    private static UUID uuid(String v){return UUID.fromString("0000"+v+"-0000-1000-8000-00805f9b34fb");}
    private static final UUID SERVICE=uuid("fff0"),NOTIFY=uuid("fff4"),WRITE=uuid("fff5"),CCCD=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private final Context context;private final Listener listener;private final String identity;
    private final Handler main=new Handler(Looper.getMainLooper());
    private BluetoothLeScanner scanner;private BluetoothGatt gatt;private BluetoothGattCharacteristic write;
    private final LinkedHashMap<String,BluetoothDevice> found=new LinkedHashMap<>();
    private final ArrayDeque<byte[]> queue=new ArrayDeque<>();private Duml.Stream stream=new Duml.Stream();
    private boolean writing,registered,discovering;private int sequence=0xc000;private long generation;
    private BleTransferPolicy transfer=new BleTransferPolicy();private BleCredentials credentials=new BleCredentials();
    private BleRegistration registration;private String approvalDiagnostic="";private boolean confirmationRetryUsed;
    private final LinkedHashSet<String> ignoredRegistrationDiagnostics=new LinkedHashSet<>();
    private final Runnable timeout;
    private final Runnable scanTimeout=this::stopScan;
    private final Runnable keepAlive=new Runnable(){public void run(){if(registered&&gatt!=null){if(queue.size()<4)enqueue(new Duml.Packet(2,0xa2,++sequence,0x40,0,1,new byte[0]).encode());main.postDelayed(this,1000);}}};
    /** Every delayed operation belongs to exactly one connection. */
    private void later(Runnable action,long delay){long own=generation;main.postDelayed(()->{if(own==generation&&gatt!=null)action.run();},delay);}
    private void discover(BluetoothGatt g){
        if(discovering)return;discovering=true;
        try{if(!g.discoverServices()){closeGatt();listener.status("Android tidak memulai penemuan layanan GATT");}}
        catch(SecurityException e){closeGatt();listener.status("Izin Bluetooth dicabut saat membaca layanan GATT");}
    }
    public BleConnector(Context context,String identity,Listener listener){this.context=context;this.identity=identity;this.listener=listener;timeout=()->{boolean pending=registration!=null&&registration.pending();closeGatt();listener.status(pending?"Batas tunggu registrasi BLE 60 detik habis · pastikan TAHAN tombol daya Neo 2–3 detik saat LED berkedip, lalu ulangi":"Bluetooth timeout; ulangi pairing di dekat Neo");};}
    public void scan(){
        stopScan();found.clear();listener.devices(new JSONArray());
        try{
            BluetoothManager manager=context.getSystemService(BluetoothManager.class);BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
            if(adapter==null||!adapter.isEnabled()){listener.status("Nyalakan Bluetooth HP terlebih dahulu");return;}
            scanner=adapter.getBluetoothLeScanner();
            scanner.startScan(null,new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),scanCallback);
            listener.status("Mencari Neo · pilih perangkat milikmu");main.postDelayed(scanTimeout,12000);
        }catch(SecurityException e){listener.status("Izin perangkat sekitar belum diberikan");}
    }
    private final ScanCallback scanCallback=new ScanCallback(){
        @Override public void onScanResult(int type,ScanResult result){
            try{
                ScanRecord record=result.getScanRecord();BluetoothDevice device=result.getDevice();
                String name=record==null?null:record.getDeviceName();if(name==null)name=device.getName();
                List<ParcelUuid> services=record==null?null:record.getServiceUuids();
                if((name==null||!name.toUpperCase(Locale.ROOT).contains("NEO"))&&(services==null||!services.contains(new ParcelUuid(SERVICE))))return;
                if(found.containsKey(device.getAddress()))return;found.put(device.getAddress(),device);
                JSONArray list=new JSONArray();for(Map.Entry<String,BluetoothDevice> e:found.entrySet())list.put(new JSONObject().put("address",e.getKey()).put("name",e.getValue().getName()==null?"DJI · periksa model Neo 1":e.getValue().getName()));listener.devices(list);
            }catch(SecurityException e){stopScan();listener.status("Izin Bluetooth berubah; berikan izin perangkat sekitar lagi");}
            catch(Exception e){listener.status("Tidak bisa membaca hasil Bluetooth");}
        }
        @Override public void onScanFailed(int code){listener.status("Pencarian Bluetooth gagal: "+code);}
    };
    public void connect(String address){
        stopScan();closeGatt();BluetoothDevice device=found.get(address);if(device==null){listener.status("Pilih Neo dari hasil pencarian");return;}
        try{listener.status("Menghubungkan Bluetooth");gatt=device.connectGatt(context,false,callback,BluetoothDevice.TRANSPORT_LE);main.postDelayed(timeout,15000);}catch(SecurityException e){listener.status("Izin Bluetooth belum diberikan");}
    }
    private final BluetoothGattCallback callback=new BluetoothGattCallback(){
        @Override public void onConnectionStateChange(BluetoothGatt g,int status,int state){main.post(()->{
            if(gatt!=g)return;
            if(status!=BluetoothGatt.GATT_SUCCESS||state==BluetoothProfile.STATE_DISCONNECTED){closeGatt();listener.status("Bluetooth terputus · "+status);return;}
            if(state==BluetoothProfile.STATE_CONNECTED){try{
                if(!BleTransferPolicy.requestLargeMtu(Build.VERSION.SDK_INT)){
                    listener.status("BLE Android 14+ · tanpa requestMtu (override 517); chunk konservatif 20 byte");discover(g);
                }else if(!g.requestMtu(BleTransferPolicy.MAX_MTU))discover(g);
            }catch(SecurityException e){closeGatt();listener.status("Izin Bluetooth dicabut saat menghubungkan");}}
        });}
        @Override public void onMtuChanged(BluetoothGatt g,int size,int status){main.post(()->{if(gatt==g){try{
            if(status==0){transfer.negotiated(size);listener.status("ATT MTU aktual="+size+" · chunk="+transfer.chunkSize());}
            else listener.status("Negosiasi ATT MTU gagal · status="+status+" · tetap chunk 20 byte");
            discover(g);
        }catch(IllegalArgumentException e){closeGatt();listener.status(e.getMessage()+" · koneksi dihentikan; MTU tidak disamarkan menjadi 500");}
        catch(SecurityException e){closeGatt();listener.status("Izin Bluetooth dicabut saat membaca layanan");}}});}
        @Override public void onServicesDiscovered(BluetoothGatt g,int status){main.post(()->{
            if(gatt!=g)return;BluetoothGattService service=g.getService(SERVICE);
            if(status!=0||service==null){closeGatt();listener.status("Layanan Neo FFF0 tidak ditemukan");return;}
            write=service.getCharacteristic(WRITE);BluetoothGattCharacteristic notify=service.getCharacteristic(NOTIFY);
            BluetoothGattDescriptor cccd=notify==null?null:notify.getDescriptor(CCCD);
            if(write==null||notify==null||cccd==null){closeGatt();listener.status("Karakteristik Neo tidak lengkap");return;}
            try{if(!g.setCharacteristicNotification(notify,true)){closeGatt();listener.status("Android menolak notifikasi lokal FFF4");return;}cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                if(!g.writeDescriptor(cccd)){closeGatt();listener.status("Notifikasi Bluetooth gagal diaktifkan");}
            }catch(SecurityException e){closeGatt();listener.status("Izin Bluetooth dicabut saat mengaktifkan notifikasi");}
        });}
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){main.post(()->{
            if(gatt==g&&d.getUuid().equals(CCCD)&&d.getCharacteristic().getUuid().equals(NOTIFY)&&!transfer.ready()){
                if(status==0){
                    // Allow 200ms settle delay after CCCD enable before first FFF5 write.
                    listener.status("Notifikasi GATT aktif · menyiapkan registrasi BLE");
                    transfer.subscribed(SystemClock.elapsedRealtime());later(BleConnector.this::register,BleTransferPolicy.SETTLE_MS);
                }else{closeGatt();listener.status("Neo menolak notifikasi Bluetooth");}
            }
        });}
        @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){main.post(()->{if(gatt!=g||!c.getUuid().equals(WRITE))return;writing=false;if(status==0){transfer.completed(SystemClock.elapsedRealtime());pump();}else{closeGatt();listener.status("Penulisan Bluetooth gagal: "+status);}});}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){byte[] bytes=c.getValue();if(bytes!=null){byte[] copy=bytes.clone();main.post(()->{if(gatt==g)receive(copy);});}}
    };
    private void register(){
        listener.status("Registrasi identitas aplikasi (07/93 + 07/45)");
        enqueue(NeoWire.registration(identity,++sequence));
        later(this::pairRequest,150);
    }
    private void pairRequest(){
        Duml.Packet request=BleRegistration.request(identity,++sequence);
        listener.status(String.format(Locale.ROOT,"Permintaan BLE 07/45 · seq=0x%04X · token DJI FLY",request.seq&65535));
        registration=new BleRegistration(request.seq);enqueue(request.encode());
    }
    private void retryPairRequest(){
        if(registered||registration==null)return;
        Duml.Packet retry=registration.retryRequest(identity,++sequence,SystemClock.elapsedRealtime());
        if(retry==null)return;
        listener.status(String.format(Locale.ROOT,"Retry BLE 07/45 satu kali · seq=0x%04X · balasan permintaan awal tetap dikenali",retry.seq&65535));
        enqueue(retry.encode());
    }
    private void requestWifiCredentials(){
        credentials=new BleCredentials();
        main.removeCallbacks(timeout);main.postDelayed(timeout,15000);
        enqueue(packet(7,new byte[0]));
        later(()->{if(registered)enqueue(packet(0x0e,new byte[0]));},120);
        main.removeCallbacks(keepAlive);main.postDelayed(keepAlive,1000);
    }
    private byte[] packet(int id,byte[] data){int seq=++sequence&65535;credentials.expect(id,seq);listener.status(String.format(Locale.ROOT,"Kueri BLE 07/%02X · seq=0x%04X",id,seq));return new Duml.Packet(2,7,seq,0x40,7,id,data).encode();}
    private void enqueue(byte[] b){int chunk=transfer.chunkSize();for(int i=0;i<b.length;i+=chunk)queue.add(Arrays.copyOfRange(b,i,Math.min(b.length,i+chunk)));pump();}
    private void pump(){
        if(writing||queue.isEmpty()||gatt==null||write==null||!transfer.ready())return;
        long delay=transfer.delay(SystemClock.elapsedRealtime());if(delay>0){later(this::pump,delay);return;}
        byte[] bytes=queue.remove();write.setValue(bytes);
        write.setWriteType((write.getProperties()&BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)!=0?BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE:BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        try{writing=true;if(!gatt.writeCharacteristic(write)){closeGatt();listener.status("Antrean Bluetooth tidak diterima Android");}else transfer.sent(SystemClock.elapsedRealtime());}
        catch(SecurityException e){closeGatt();listener.status("Izin Bluetooth dicabut saat mengirim");}
    }
    private void receive(byte[] bytes){
        for(Duml.Packet p:stream.feed(bytes)){
            if(p.set!=7)continue;
            if(p.id==0x46&&(p.type&0x80)==0){
                long now=SystemClock.elapsedRealtime();
                String metadata=BleRegistration.noticeDiagnostic(p,registration,now);
                if(!metadata.equals(approvalDiagnostic)){approvalDiagnostic=metadata;listener.status(metadata);}
                if(registration!=null&&registration.isApprovalTimeout(p,now)){
                    closeGatt();
                    listener.status("Pairing berakhir tanpa persetujuan (07/46=02). Penyebab fisik belum diketahui; ulangi pairing dan simpan diagnostik.");
                    return;
                }
                Duml.Packet ack=registration==null?null:registration.confirmationAck(p,now);
                if(ack!=null){
                    if(queue.size()>=16){closeGatt();listener.status("Antrean ACK BLE penuh; ulangi pairing");return;}
                    enqueue(ack.encode());
                    listener.status("ACK penerimaan 07/46 ("+p.payload.length+" byte) diantrekan · menunggu hasil registrasi 07/45=00/01");
                    if(!confirmationRetryUsed){
                        confirmationRetryUsed=true;
                        later(this::retryPairRequest,150);
                        main.removeCallbacks(timeout);main.postDelayed(timeout,15000);
                    }
                }
                continue;
            }
            if(p.id==0x45){
                if(registration==null)continue;
                boolean wasPending=registration.pending();long now=SystemClock.elapsedRealtime();BleRegistration.Result result=registration.receive(p,now);
                if(result==BleRegistration.Result.IGNORED){
                    String metadata=String.format(Locale.ROOT,"Registrasi BLE 07/45 diabaikan · sumber=0x%02X · tujuan=0x%02X · seq=0x%04X · flags=0x%02X · panjang=%d",p.sender,p.receiver,p.seq,p.type,p.payload.length);
                    if(ignoredRegistrationDiagnostics.size()<12&&ignoredRegistrationDiagnostics.add(metadata))listener.status(metadata);
                    continue;
                }
                if(result==BleRegistration.Result.PENDING){
                    main.removeCallbacks(timeout);main.postDelayed(timeout,registration.remaining(now));
                    if(!wasPending)listener.status("Menunggu persetujuan Neo (00/02) · TAHAN tombol daya Neo 2–3 detik sekarang sampai lampu berkedip cepat / bunyi bip.");
                    continue;
                }
                if(result==BleRegistration.Result.TIMED_OUT){closeGatt();listener.status("Batas tunggu registrasi BLE 60 detik habis · tahan tombol daya Neo 2–3 detik saat mengulang");continue;}
                if(result==BleRegistration.Result.ACCEPTED){
                    registered=true;listener.status("Registrasi BLE diterima (00/01); membaca SSID & sandi Wi-Fi");
                    requestWifiCredentials();
                }else{
                    String code=p.payload.length>0?String.format(Locale.ROOT,"0x%02X",Duml.u(p.payload[0])):"tanpa kode";
                    if(p.payload.length>1)code+=String.format(Locale.ROOT,"/0x%02X",Duml.u(p.payload[1]));
                    listener.status("Registrasi aplikasi ditolak Neo · "+code+" · panjang="+p.payload.length+". Periksa diagnostik perangkat.");
                    closeGatt();
                }
            }
            if(registered&&(p.id==7||p.id==0x0e)){
                BleCredentials.Result result=credentials.receive(p);
                listener.status(String.format(Locale.ROOT,"Respons BLE 07/%02X · seq=0x%04X · flags=0x%02X · panjang=%d · %s",p.id,p.seq,p.type,p.payload.length,result));
                if(result==BleCredentials.Result.COMPLETE){main.removeCallbacks(timeout);listener.status("Wi-Fi Neo terbaca · meminta jaringan Android");listener.credentials(credentials.ssid(),credentials.password());}
            }
        }
    }
    public void stopScan(){main.removeCallbacks(scanTimeout);if(scanner!=null)try{scanner.stopScan(scanCallback);}catch(SecurityException ignored){}scanner=null;}
    public void close(){stopScan();closeGatt();}
    private void closeGatt(){generation++;main.removeCallbacks(timeout);main.removeCallbacks(keepAlive);registered=discovering=false;registration=null;approvalDiagnostic="";confirmationRetryUsed=false;ignoredRegistrationDiagnostics.clear();writing=false;transfer=new BleTransferPolicy();credentials=new BleCredentials();queue.clear();stream=new Duml.Stream();write=null;BluetoothGatt old=gatt;gatt=null;if(old!=null){try{old.disconnect();old.close();}catch(SecurityException ignored){}}}
}
