#!/usr/bin/env python3
"""The real PreviewNotificationArtist source under a JVM WebService stub (not Android, not a Spotify session).

Each step mirrors a caller: sent() is what AndBridge.recMediaStatus does after storing WebService.v/u,
glass() is what the controller does for each player payload. Covers the six required cases and the
bridge thread racing the Glass thread on WebService.u.
"""
import os
import subprocess
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
STUBS = {
'com/melodix/music/WebService.java': 'package com.melodix.music; public class WebService { public static String u="No Artist", v="No Track"; }',
'com/melodix/music/NotificationArtistTest.java': r'''package com.melodix.music;
public class NotificationArtistTest {
 static void yes(boolean b,String what){if(!b)throw new AssertionError(what+": v="+WebService.v+" u="+WebService.u);}
 static void reset(){PreviewNotificationArtist.sentTitle=PreviewNotificationArtist.sentArtist=PreviewNotificationArtist.glassTitle=PreviewNotificationArtist.glassArtist="";WebService.v="No Track";WebService.u="No Artist";}
 // What AndBridge.recMediaStatus does: raw stores, then sent() (its own zi1.b(false) follows).
 static void bridge(String title,String artist){WebService.v=title;WebService.u=artist;PreviewNotificationArtist.sent(title,artist);}
 public static void main(String[] a)throws Exception{
  // 1. Missing in the notification, available in Glass: filled, in either arrival order, with a republish.
  reset();bridge("Everyday","No Artist");yes(WebService.u.equals("No Artist"),"1 before Glass");
  yes(PreviewNotificationArtist.glass("Everyday","Jon Lajoie"),"1 republish");yes(WebService.u.equals("Jon Lajoie"),"1 Glass after");
  reset();yes(!PreviewNotificationArtist.glass("Everyday","Jon Lajoie"),"1 nothing to fill yet");bridge("Everyday","No Artist");yes(WebService.u.equals("Jon Lajoie"),"1 Glass before");
  // 2. Already correct: never replaced, not even by a different Glass artist for the same title.
  reset();bridge("Everyday","Jon Lajoie");yes(!PreviewNotificationArtist.glass("Everyday","Someone Else"),"2 no republish");yes(WebService.u.equals("Jon Lajoie"),"2 kept");
  bridge("Everyday","Jon Lajoie");yes(WebService.u.equals("Jon Lajoie"),"2 kept on the next status");
  // 3. Different tracks between the two sources: no transfer either way.
  reset();bridge("Teeth","No Artist");yes(!PreviewNotificationArtist.glass("Everyday","Jon Lajoie"),"3 Glass other title");yes(WebService.u.equals("No Artist"),"3 kept");
  reset();PreviewNotificationArtist.glass("Everyday","Jon Lajoie");bridge("Teeth","No Artist");yes(WebService.u.equals("No Artist"),"3 bridge other title");
  // 4. Stale metadata arriving late: a Glass payload for the previous track, or a bridge status for it.
  reset();bridge("A","No Artist");bridge("B","No Artist");yes(!PreviewNotificationArtist.glass("A","Artist A"),"4 late Glass");yes(WebService.u.equals("No Artist"),"4 not A's artist");
  yes(PreviewNotificationArtist.glass("B","Artist B"),"4 then B");yes(WebService.u.equals("Artist B"),"4 B filled");
  bridge("A","No Artist");yes(WebService.u.equals("No Artist"),"4 late bridge status for A keeps no artist, not B's");
  // 5. Empty or generic artist, never written; a generic title is never matched.
  reset();PreviewNotificationArtist.glass("Everyday","Jon Lajoie");bridge("Everyday","");yes(WebService.u.equals("Jon Lajoie"),"5 empty filled");
  reset();bridge("Everyday","No Artist");for(String bad:new String[]{"","  ","No Artist","no artist","Aucun titre","Lecture arrêtée","Aucune lecture en cours",null})yes(!PreviewNotificationArtist.glass("Everyday",bad),"5 generic Glass artist "+bad);
  yes(WebService.u.equals("No Artist"),"5 never written");
  reset();PreviewNotificationArtist.glass("No Track","X");bridge("No Track","No Artist");yes(WebService.u.equals("No Artist"),"5 generic title");
  // 6. Rapid track change: only the track the notification shows now can be filled.
  reset();bridge("A","No Artist");bridge("B","No Artist");yes(!PreviewNotificationArtist.glass("A","Artist A"),"6 A late");
  bridge("C","No Artist");yes(!PreviewNotificationArtist.glass("B","Artist B"),"6 B late");yes(WebService.u.equals("No Artist"),"6 none yet");
  yes(PreviewNotificationArtist.glass("C","Artist C"),"6 C");yes(WebService.u.equals("Artist C"),"6 C filled");
  yes(!PreviewNotificationArtist.glass("C","Artist C"),"6 same payload again: no second republish");
  bridge("C","No Artist");yes(WebService.u.equals("Artist C"),"6 repeated status keeps C's artist");
  // A Glass payload between the bridge's raw stores and its sent(): the raw pair is the newer one.
  reset();bridge("A","No Artist");WebService.v="B";WebService.u="No Artist";
  yes(!PreviewNotificationArtist.glass("A","Artist A"),"raw title B already stored");yes(WebService.u.equals("No Artist"),"A's artist not on B");
  reset();bridge("A","No Artist");WebService.v="B";WebService.u="Bridge B";
  yes(!PreviewNotificationArtist.glass("B","Glass B"),"raw real artist for B already stored");yes(WebService.u.equals("Bridge B"),"real artist not replaced");
  PreviewNotificationArtist.sent("B","Bridge B");yes(WebService.u.equals("Bridge B"),"then sent keeps it");
  // Bridge thread racing the Glass thread: after each status, the notification shows no artist or the artist
  // of its own title, never another track's.
  reset();final String[] titles={"T0","T1","T2","T3"};final boolean[] stop={false};
  Thread g=new Thread(new Runnable(){public void run(){for(int i=0;!stop[0];i++){String t=titles[i%4];PreviewNotificationArtist.glass(t,"Artist "+t);}}});
  g.start();
  for(int i=0;i<200000;i++){String t=titles[(i/3)%4];bridge(t,"No Artist");
   synchronized(PreviewNotificationArtist.class){String u=WebService.u;yes(u.equals("No Artist")||u.equals("Artist "+WebService.v),"race "+i);}}
  stop[0]=true;g.join();
  System.out.println("Notification artist JVM test passed (not Android, no Spotify session)");
 }
}''',
}

def main():
    with tempfile.TemporaryDirectory(prefix='preview-notification-artist-jvm-') as tmp:
        root = Path(tmp); files = [str(HERE / 'preview-player/PreviewNotificationArtist.java')]
        for name, content in STUBS.items():
            p = root/name; p.parent.mkdir(parents=True, exist_ok=True); p.write_text(content, encoding='utf8'); files.append(str(p))
        out = root/'classes'; out.mkdir()
        java = os.environ.get('PREVIEW_TEST_JAVA', 'java')
        ecj = os.environ.get('PREVIEW_TEST_ECJ')
        compile_command = ([java, '-cp', ecj, 'org.eclipse.jdt.internal.compiler.batch.Main'] if ecj else ['javac'])
        subprocess.run(compile_command + ['-encoding', 'UTF-8', '-source', '8', '-target', '8', '-d', str(out)] + files, check=True)
        subprocess.run([java, '-cp', str(out), 'com.melodix.music.NotificationArtistTest'], check=True)

if __name__ == '__main__': main()
