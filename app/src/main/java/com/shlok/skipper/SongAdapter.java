package com.shlok.skipper;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class SongAdapter extends RecyclerView.Adapter<SongAdapter.SongViewHolder> {

    private List<String> songs;
    private Context context;
    private Map<String, Integer> rankMap;

    public SongAdapter(Context ctx, List<String> songs, Map<String, Integer> rankMap) {
        this.context = ctx;
        this.songs = songs;
        this.rankMap = rankMap;
    }

    @NonNull
    @Override
    public SongViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new SongViewHolder(LayoutInflater.from(context)
                .inflate(R.layout.item_song, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull SongViewHolder holder, int position) {
        String songName = songs.get(position);

        // Remove listener before updating UI
        holder.checkRank.setOnCheckedChangeListener(null);

        holder.textSong.setText(songName.replace(".mp3", "")); // ✅ Remove .mp3 extension for display

        if (rankMap.containsKey(songName)) {
            holder.checkRank.setChecked(true);
            holder.textRank.setText(String.valueOf(rankMap.get(songName)));
        } else {
            holder.checkRank.setChecked(false);
            holder.textRank.setText("—");
        }

        // Add listener AFTER setting state
        holder.checkRank.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked) {
                int nextRank = rankMap.size() + 1;
                rankMap.put(songName, nextRank);
                holder.textRank.setText(String.valueOf(nextRank));
            } else {
                rankMap.remove(songName);
                fixRanks();
                holder.textRank.setText("—");

                notifyDataSetChanged();
            }

            saveRanks();
        });

        // ✅ Handle delete button click
        holder.buttonDelete.setOnClickListener(v -> {
            showDeleteConfirmation(songName, position);
        });
    }

    // ✅ Show confirmation dialog before deleting
    private void showDeleteConfirmation(String songName, int position) {
        new AlertDialog.Builder(context)
                .setTitle("Delete Song")
                .setMessage("Are you sure you want to delete \"" + songName.replace(".mp3", "") + "\"?")
                .setPositiveButton("Delete", (dialog, which) -> {
                    deleteSong(songName, position);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ✅ Delete song from storage and list
    private void deleteSong(String songName, int position) {
        try {
            // Delete from internal storage
            File songsFolder = new File(context.getFilesDir(), "songs");
            File songFile = new File(songsFolder, songName);

            boolean deleted = songFile.delete();

            if (deleted) {
                // Remove from rank map if it was ranked
                if (rankMap.containsKey(songName)) {
                    rankMap.remove(songName);
                    fixRanks();
                    saveRanks();
                }

                // Remove from list
                songs.remove(position);

                // Notify adapter
                notifyItemRemoved(position);
                notifyItemRangeChanged(position, songs.size());

                Toast.makeText(context, "Song deleted successfully", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(context, "Failed to delete song", Toast.LENGTH_SHORT).show();
            }

        } catch (Exception e) {
            Toast.makeText(context, "Error deleting song: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void fixRanks() {
        List<Map.Entry<String, Integer>> list =
                new ArrayList<>(rankMap.entrySet());

        // sort by rank
        list.sort(Map.Entry.comparingByValue());

        // reassign 1,2,3...
        rankMap.clear();
        int r = 1;
        for (Map.Entry<String, Integer> e : list) {
            rankMap.put(e.getKey(), r++);
        }
    }

    private void saveRanks() {
        SharedPreferences prefs = context.getSharedPreferences("song_ranks", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        editor.clear();

        for (Map.Entry<String, Integer> entry : rankMap.entrySet()) {
            editor.putInt(entry.getKey(), entry.getValue());
        }

        editor.apply();
    }

    @Override
    public int getItemCount() {
        return songs.size();
    }

    static class SongViewHolder extends RecyclerView.ViewHolder {

        TextView textSong, textRank;
        CheckBox checkRank;
        ImageButton buttonDelete; // ✅ Delete button

        public SongViewHolder(@NonNull View itemView) {
            super(itemView);

            textSong = itemView.findViewById(R.id.textSong);
            textRank  = itemView.findViewById(R.id.textRank);
            checkRank = itemView.findViewById(R.id.checkRank);
            buttonDelete = itemView.findViewById(R.id.buttonDelete); // ✅ Initialize delete button
        }
    }
}