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
        System.out.println("Artist ID: " + artistId);

        ArrayList<Song> songs = getTopSongs(artistId, 20);
        for (Song song : songs) {
            System.out.println(song.getPopularityRank() + ". " + song.getTitle());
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
            songs.add(new Song(s.get("title").getAsString(), s.get("url").getAsString(), rank));
            rank++;
        }
        return songs;
    }
}