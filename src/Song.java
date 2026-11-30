public class Song {
    private String title;
    private String artist;
    private String url;
    private int popularityRank;
    private String matchingLine;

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

    public String getMatchingLine() {
        return matchingLine;
    }

    public void setMatchingLine(String matchingLine) {
        this.matchingLine = matchingLine;
    }
}