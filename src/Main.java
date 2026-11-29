import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

public class Main {
    static String token = System.getenv("GENIUS_ACCESS_TOKEN");
    static HttpClient client = HttpClient.newHttpClient();

    public static void main(String[] args) throws Exception {
        String artist = "Lil Uzi Vert";

        int artistId = findArtistId(artist);
        if (artistId == -1) {
            System.out.println("Artist not found.");
            return;
        }

        ArrayList<Song> songs = getTopSongs(artistId, 20);

        // Test: print the lyrics of the most popular song
        Song first = songs.get(0);
        System.out.println("Lyrics for: " + first.getTitle() + " by " + first.getArtist());
        String lyrics = getLyrics(first);
        if (lyrics.isEmpty()) {
            System.out.println("No lyrics found.");
        } else {
            System.out.println(lyrics);
        }
    }

    // Sends a request to Genius and returns the JSON text
    static String get(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        return response.body();
    }

    // Searches the artist's name and returns their Genius ID (-1 if not found)
    static int findArtistId(String artist) throws Exception {
        String json = get("https://api.genius.com/search?q="
                + URLEncoder.encode(artist, StandardCharsets.UTF_8));

        JsonArray hits = JsonParser.parseString(json).getAsJsonObject()
                .getAsJsonObject("response")
                .getAsJsonArray("hits");

        for (JsonElement hit : hits) {
            JsonObject primaryArtist = hit.getAsJsonObject()
                    .getAsJsonObject("result")
                    .getAsJsonObject("primary_artist");
            if (primaryArtist.get("name").getAsString().equalsIgnoreCase(artist)) {
                return primaryArtist.get("id").getAsInt();
            }
        }
        return -1;
    }

    // Gets the artist's songs, most popular first, as Song objects
    static ArrayList<Song> getTopSongs(int artistId, int count) throws Exception {
        String json = get("https://api.genius.com/artists/" + artistId
                + "/songs?sort=popularity&per_page=" + count);

        JsonArray songList = JsonParser.parseString(json).getAsJsonObject()
                .getAsJsonObject("response")
                .getAsJsonArray("songs");

        ArrayList<Song> songs = new ArrayList<>();
        int rank = 1;
        for (JsonElement element : songList) {
            JsonObject s = element.getAsJsonObject();
            String title = s.get("title").getAsString();
            String mainArtist = s.getAsJsonObject("primary_artist").get("name").getAsString();
            String url = s.get("url").getAsString();
            songs.add(new Song(title, mainArtist, url, rank));
            rank++;
        }
        return songs;
    }

    // Asks LRCLIB for a song's lyrics (returns "" if none found)
    static String getLyrics(Song song) throws Exception {
        // Remove things like "(Ft. Future)" from the title so LRCLIB can match it
        String title = song.getTitle().replaceAll("\\s*\\(.*?\\)", "").trim();

        String url = "https://lrclib.net/api/search?track_name="
                + URLEncoder.encode(title, StandardCharsets.UTF_8)
                + "&artist_name=" + URLEncoder.encode(song.getArtist(), StandardCharsets.UTF_8);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("User-Agent", "Lyric-Finder (github.com/HakerLouis/Lyric-Finder)")
                .GET()
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        // LRCLIB returns a list of matches; use the first one that has lyrics
        JsonArray results = JsonParser.parseString(response.body()).getAsJsonArray();
        for (JsonElement result : results) {
            JsonObject r = result.getAsJsonObject();
            if (r.has("plainLyrics") && !r.get("plainLyrics").isJsonNull()) {
                return r.get("plainLyrics").getAsString();
            }
        }
        return "";
    }
}