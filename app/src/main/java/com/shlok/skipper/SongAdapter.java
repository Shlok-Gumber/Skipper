package com.shlok.skipper;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class SongAdapter extends RecyclerView.Adapter<SongAdapter.SongViewHolder> {

    private List<String> songs;
    private Context context;
    private Map<String, Integer> rankMap; // song → rank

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

        // ✨ FIX 1: Remove listener before binding
        holder.checkRank.setOnCheckedChangeListener(null);

        holder.textSong.setText(songName);

        if (rankMap.containsKey(songName)) {
            holder.checkRank.setChecked(true);
            holder.textRank.setText(String.valueOf(rankMap.get(songName)));
        } else {
            holder.checkRank.setChecked(false);
            holder.textRank.setText("—");
        }

        // ✨ FIX 2: Add listener AFTER checkbox state is set
        holder.checkRank.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked) {
                int nextRank = rankMap.size() + 1;
                rankMap.put(songName, nextRank);
            } else {
                rankMap.remove(songName);
                fixRanks();
            }

            saveRanks();

            // ✨ FIX 3: Update safely (AFTER layout)
            buttonView.post(() -> notifyDataSetChanged());
        });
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

        public SongViewHolder(@NonNull View itemView) {
            super(itemView);

            textSong = itemView.findViewById(R.id.textSong);
            textRank  = itemView.findViewById(R.id.textRank);
            checkRank = itemView.findViewById(R.id.checkRank);
        }
    }
}

