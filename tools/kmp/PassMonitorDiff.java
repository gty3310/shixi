import java.util.*;
/** 对拍样例（用法见 tools/kmp/diff.sh）：旧 Java 与新 Kotlin 喂同一串随机操作，逐步比对事件与快照（UUID 按出现次序归一）。 */
public class PassMonitorDiff {
  static int SEED;
  static String norm(String k, Map<String,Integer> m){ if(k==null)return "null"; String[] a=k.split("\\|",-1); for(int i=0;i<a.length;i++) if(a[i].matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")) a[i]="u"+m.computeIfAbsent(a[i],x->m.size()); return String.join("|",a);}
  static String ev(List<?> l, Map<String,Integer> m) throws Exception { StringBuilder b=new StringBuilder(); for(Object e:l){ for(String f:new String[]{"chapter","chapterIndex","dedupKey","bookId","trackId"}){Object v=e.getClass().getField(f).get(e); b.append(f.equals("dedupKey")?norm((String)v,m):v).append(',');} b.append(';');} return b.toString();}
  static String snap(Object s, Map<String,Integer> m) throws Exception { TreeMap<String,String> t=new TreeMap<>(); for(var f:s.getClass().getFields()){Object v=f.get(s); t.put(f.getName(), v instanceof String? norm((String)v,m):String.valueOf(v));} return t.toString();}
  public static void main(String[] z) throws Exception {
    SEED=Integer.parseInt(z[0]); long steps=0, evs=0;
    for(int seed=SEED;seed<SEED+1500;seed++){ Random r=new Random(seed); var o=new old.PassMonitor(); var n=new com.ti.songdu.PassMonitor(); Map<String,Integer> mo=new HashMap<>(), mn=new HashMap<>(); long pos=0,total=0;
      String hist="";
      for(int k=0;k<60;k++){ String a="",b=""; int op= k==0?0:r.nextInt(30);
        if(op==0){ int c=r.nextInt(5); long[] st=new long[c],en=new long[c],ls=new long[c]; long p=0; for(int i=0;i<c;i++){ st[i]=p; p+= r.nextInt(8)==0?0:500+r.nextInt(30000); en[i]=p; ls[i]= r.nextInt(5)==0||en[i]==st[i]?-1: Math.max(st[i],en[i]-r.nextInt(6000)); } total=p; String t=r.nextInt(6)==0?(r.nextBoolean()?"":null):"t"+r.nextInt(3), bk=r.nextInt(8)==0?null:"bk"; int g=r.nextInt(4)-1; long[] l=r.nextInt(4)==0?null:ls;
          o.loadTrack(t,bk,g,st,en,l); n.loadTrack(t,bk,g,st,en,l); pos=0; }
        else if(op<19){ pos+=r.nextInt(3)==0? r.nextInt(9000): r.nextInt(700); boolean pl=r.nextInt(10)>0; a=ev(o.onSample(pos,pl),mo); b=ev(n.onSample(pos,pl),mn);} 
        else if(op<23){ pos=total==0?0:(long)(r.nextDouble()*(total+1500)); o.onSeek(pos); n.onSeek(pos);} 
        else if(op==23){ a=ev(o.onTrackEnded(),mo); b=ev(n.onTrackEnded(),mn);} 
        else if(op==24){ a=ev(o.onLeave(),mo); b=ev(n.onLeave(),mn);} 
        else if(op==25){ int c=r.nextInt(6)-1; pos=total==0?0:(long)(r.nextDouble()*total); o.rewindTo(c,pos); n.rewindTo(c,pos);} 
        else if(op==26){ pos=total==0?0:(long)(r.nextDouble()*total)-50; o.retarget(pos); n.retarget(pos);} 
        else if(op==27){ int c=r.nextInt(6)-1; o.sealChapter(c); n.sealChapter(c);} 
        else if(op==28){ o.stampDate("2026-01-0"+k%9); n.stampDate("2026-01-0"+k%9);} 
        else { int c=r.nextInt(6)-1; a=""+o.positionInOpenTail(pos,c)+o.sameTrack("t1")+o.isLive(); b=""+n.positionInOpenTail(pos,c)+n.sameTrack("t1")+n.isLive(); a+=ev(old.PassMonitor.eventsDue(o.snapshot()),mo); b+=ev(com.ti.songdu.PassMonitor.eventsDue(n.snapshot()),mn);} 
        String so=snap(o.snapshot(),mo)+o.revision(), sn=snap(n.snapshot(),mn)+n.revision(); steps++; if(a.contains(";"))evs++;
        if(!a.equals(b)||!so.equals(sn)) { System.out.println("DIFF seed="+seed+" step="+k+" op="+op+"\n"+a+"\n"+b+"\n"+so+"\n"+sn); System.exit(1);} } }
    long feed=0; for(int seed=SEED;seed<SEED+1500;seed++){ Random r=new Random(seed); int[] c=new int[1+r.nextInt(4)]; for(int i=0;i<c.length;i++)c[i]=r.nextInt(5); var co=new old.SentenceCoord(c); var cn=new com.ti.songdu.SentenceCoord(c); if(co.total()==0)continue; var o=new old.ReadAloudPassFeed(); var n=new com.ti.songdu.ReadAloudPassFeed(); o.load("b",co); n.load("b",cn); Map<String,Integer> mo=new HashMap<>(), mn=new HashMap<>(); int f=0; for(int k=0;k<40;k++){ String a="",b=""; int op=r.nextInt(8); double fr=r.nextDouble()*1.2-0.1; if(op<3){a=ev(o.onProgress(f,fr,op>0),mo);b=ev(n.onProgress(f,fr,op>0),mn);} else if(op<6){int nx=f+1<co.total()?f+1:(r.nextBoolean()?-1:0); if(r.nextInt(6)==0)nx=r.nextInt(co.total()); a=ev(o.onSentenceDone(f,nx),mo); b=ev(n.onSentenceDone(f,nx),mn); f=Math.max(0,nx);} else if(op==6){f=r.nextInt(co.total());o.onJump(f);n.onJump(f);} else {a=ev(o.onLeave(),mo);b=ev(n.onLeave(),mn);} feed++; if(!a.equals(b)||!snap(o.monitor().snapshot(),mo).equals(snap(n.monitor().snapshot(),mn))||co.pos(f,fr)!=cn.pos(f,fr)||co.flatOf(k*7777L-9000)!=cn.flatOf(k*7777L-9000)||co.chapterOf(f+k-5)!=cn.chapterOf(f+k-5)||!Arrays.equals(co.lastStarts(),cn.lastStarts())){System.out.println("FEED DIFF "+seed+" "+k);System.exit(1);} } }
    System.out.println("一致：monitor "+steps+" 步（出事件 "+evs+" 次），朗读接入 "+feed+" 步");
  }}
