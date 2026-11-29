public class Song {
    private String title;
    private String url;
    private int popularityRank;

    public Song(String title, String url, int popularityRank) {
        this.title = title;
        this.url = url;
        this.popularityRank = popularityRank;
    }

    public String getTitle() {
        return title;
    }

    public String getUrl() {
        return url;
    }

    public int getPopularityRank() {
        return popularityRank;
    }
}