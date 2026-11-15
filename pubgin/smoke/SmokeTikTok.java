import dev.lavalink.tiktok.*;
import com.sedmelluq.discord.lavaplayer.track.*;

public class Smoke {
    public static void main(String[] args) {
        TikTokAudioSourceManager mgr = new TikTokAudioSourceManager();
        AudioItem item = mgr.loadItem(null, new AudioReference("https://www.tiktok.com/@tiktok/video/7106594312292453675", null));
        if (item instanceof AudioTrack) {
            AudioTrackInfo info = ((AudioTrack) item).getInfo();
            System.out.println("TITLE=" + info.title);
            System.out.println("AUTHOR=" + info.author);
            System.out.println("LENGTH=" + info.length);
            System.out.println("ARTWORK=" + info.artworkUrl);
            System.out.println("URI=" + info.uri);
        } else {
            System.out.println("ITEM=" + item);
        }
    }
}
