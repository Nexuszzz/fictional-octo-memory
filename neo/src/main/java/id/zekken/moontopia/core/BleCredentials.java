package id.zekken.moontopia.core;

import java.nio.ByteBuffer;
import java.nio.charset.*;

/** Correlates 07/07 + 07/0E query replies; never logs credential values. */
public final class BleCredentials {
    public enum Result { IGNORED, INVALID, VALUE, COMPLETE }
    private int ssidSeq=-1,passwordSeq=-1;
    private String ssid="",password="";
    private boolean delivered;
    public void expect(int id,int seq){if(id==7)ssidSeq=seq&65535;else if(id==14)passwordSeq=seq&65535;else throw new IllegalArgumentException("Wi-Fi command");}
    public String ssid(){return ssid;}
    public String password(){return password;}
    public Result receive(Duml.Packet p){
        if(delivered||p.set!=7||p.sender!=7||p.receiver!=2||(p.type&0x80)==0)return Result.IGNORED;
        int expected=p.id==7?ssidSeq:p.id==14?passwordSeq:-1;
        if(expected<0||p.seq!=expected)return Result.IGNORED;
        // Existing Neo layout has a two-byte prefix; byte 1 remains opaque metadata.
        if(p.payload.length<=2||p.payload[0]!=0)return Result.INVALID;
        int end=p.payload.length;
        for(int i=2;i<p.payload.length;i++)if(p.payload[i]==0){end=i;for(int j=i;j<p.payload.length;j++)if(p.payload[j]!=0)return Result.INVALID;break;}
        if(end==2)return Result.INVALID;
        final String value;
        try{value=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(p.payload,2,end-2)).toString();}
        catch(CharacterCodingException e){return Result.INVALID;}
        if(p.id==7){ssid=value;ssidSeq=-1;}else{password=value;passwordSeq=-1;}
        if(!ssid.isEmpty()&&!password.isEmpty()){delivered=true;return Result.COMPLETE;}
        return Result.VALUE;
    }
}
