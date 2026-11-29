public class Song {
    private String title;
    private String artist;
    private String url;
    private int popularityRank;

    public Song(String title, String artist, String url, int popularityRank) {
        this.title = title;
        this.artist = artist;
        this.url = url;
        this.popularityRank = popularityRank;
    }

    public String getTitle() {
        return title;
    }

    public String getArtist() {
        return artist;
    }

    public String getUrl() {
        return url;
    }

    public int getPopularityRank() {
        return popularityRank;
    }
}