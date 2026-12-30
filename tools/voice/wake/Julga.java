import java.nio.file.*;import java.util.*;import tech.elonext.ai.voice.WakeWord;
public class Julga{public static void main(String[] a)throws Exception{Map<String,int[]> r=new TreeMap<>();
 Map<String,String> n=new HashMap<>();n.put("elonext","Elonext");n.put("nexus","Nexus");n.put("jarvis","Jarvis, Javis");n.put("assistente","Assistente");n.put("it","IT");
 WakeWord all=WakeWord.fromList("Elonext, IT, Jarvis, Javis");
 for(String l:Files.readAllLines(Paths.get(a[0]))){String[] p=l.split("\t",-1);
  if(p[0].equals("-")){int[] c=r.computeIfAbsent("falsos nomes padrao",k->new int[2]);c[1]++;if(all.find(p[4]).found){c[0]++;System.out.println("FALSO "+p[4]);}continue;}
  for(String k:new String[]{p[0]+" "+p[2],p[0]+" "+p[1]+" "+p[2]}){int[] c=r.computeIfAbsent(k,z->new int[2]);c[1]++;if(WakeWord.fromList(n.get(p[0])).find(p[4]).found)c[0]++;}}
 for(Map.Entry<String,int[]> e:r.entrySet())System.out.println(e.getKey()+": "+e.getValue()[0]+"/"+e.getValue()[1]+" = "+100*e.getValue()[0]/e.getValue()[1]+"%");}}
