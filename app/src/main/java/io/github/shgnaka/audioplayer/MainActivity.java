package io.github.shgnaka.audioplayer;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;

import com.google.common.util.concurrent.ListenableFuture;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;

public final class MainActivity extends Activity {
    private static final int PICK_AUDIO = 1;
    private static final int READ_GRANT = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final String LAST_RADIO_URL = "last_radio_url";
    private static final String PENDING_FILES = "pending_files";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onEvents(Player player, Player.Events events) {
            render();
        }
    };
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updatePosition();
            handler.postDelayed(this, 500);
        }
    };

    private ListenableFuture<MediaController> connection;
    private MediaController controller;
    private ArrayList<Uri> pendingFiles;
    private boolean draggingPosition;
    private TextView nowPlaying;
    private TextView status;
    private TextView time;
    private SeekBar position;
    private Button previous;
    private Button playPause;
    private Button next;
    private Button chooseAudio;
    private Button playRadio;
    private EditText radioUrl;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.player);
        applyInsets();

        nowPlaying = findViewById(R.id.now_playing);
        status = findViewById(R.id.status);
        time = findViewById(R.id.time);
        position = findViewById(R.id.position);
        previous = findViewById(R.id.previous);
        playPause = findViewById(R.id.play_pause);
        next = findViewById(R.id.next);
        chooseAudio = findViewById(R.id.choose_audio);
        playRadio = findViewById(R.id.play_radio);
        radioUrl = findViewById(R.id.radio_url);
        radioUrl.setText(getPreferences(MODE_PRIVATE).getString(LAST_RADIO_URL, ""));
        if (state != null) {
            pendingFiles = state.getParcelableArrayList(PENDING_FILES);
        }

        previous.setOnClickListener(v -> controller.seekToPreviousMediaItem());
        next.setOnClickListener(v -> controller.seekToNextMediaItem());
        playPause.setOnClickListener(v -> togglePlayback());
        chooseAudio.setOnClickListener(v -> openFilePicker());
        playRadio.setOnClickListener(v -> playRadioStream());
        position.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && !draggingPosition) {
                    seekToProgress(progress);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                draggingPosition = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                draggingPosition = false;
                seekToProgress(bar.getProgress());
            }
        });
        render();
    }

    private void applyInsets() {
        if (Build.VERSION.SDK_INT >= 30) {
            findViewById(R.id.screen).setOnApplyWindowInsetsListener((view, insets) -> {
                Insets padding = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(padding.left, padding.top, padding.right, padding.bottom);
                return insets;
            });
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        status.setText(R.string.connecting);
        SessionToken token = new SessionToken(this, new ComponentName(this, PlaybackService.class));
        ListenableFuture<MediaController> request = new MediaController.Builder(this, token).buildAsync();
        connection = request;
        request.addListener(() -> {
            if (connection != request) {
                return;
            }
            try {
                controller = request.get();
                controller.addListener(listener);
                playPendingFiles();
                render();
            } catch (ExecutionException e) {
                status.setText(R.string.connection_failed);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                status.setText(R.string.connection_failed);
            }
        }, command -> handler.post(command));
        handler.post(ticker);
    }

    @Override
    protected void onStop() {
        handler.removeCallbacks(ticker);
        if (controller != null) {
            controller.removeListener(listener);
            controller = null;
        }
        MediaController.releaseFuture(connection);
        connection = null;
        draggingPosition = false;
        render();
        super.onStop();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putParcelableArrayList(PENDING_FILES, pendingFiles);
    }

    private void openFilePicker() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("audio/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(picker, PICK_AUDIO);
        } catch (ActivityNotFoundException e) {
            status.setText(R.string.file_picker_missing);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_AUDIO || resultCode != RESULT_OK || data == null) {
            return;
        }
        Set<Uri> readableFiles = new LinkedHashSet<>();
        ClipData selection = data.getClipData();
        if (selection != null) {
            for (int i = 0; i < selection.getItemCount(); i++) {
                addFile(selection.getItemAt(i).getUri(), readableFiles);
            }
        } else {
            addFile(data.getData(), readableFiles);
        }
        if (!readableFiles.isEmpty()) {
            pendingFiles = new ArrayList<>(readableFiles);
            playPendingFiles();
        }
    }

    private void addFile(Uri uri, Set<Uri> files) {
        if (uri == null) {
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(uri, READ_GRANT);
        } catch (SecurityException ignored) {
            // Some providers only grant access for the current activity task.
        }
        files.add(uri);
    }

    private void playPendingFiles() {
        if (controller == null || pendingFiles == null) {
            return;
        }
        List<MediaItem> items = new ArrayList<>();
        for (Uri file : pendingFiles) {
            items.add(mediaItem(file, displayName(file)));
        }
        controller.setMediaItems(items);
        controller.prepare();
        controller.play();

        Set<Uri> activeFiles = new LinkedHashSet<>(pendingFiles);
        pendingFiles = null;
        for (android.content.UriPermission permission : getContentResolver().getPersistedUriPermissions()) {
            if (permission.isReadPermission() && !activeFiles.contains(permission.getUri())) {
                getContentResolver().releasePersistableUriPermission(permission.getUri(), READ_GRANT);
            }
        }
    }

    private String displayName(Uri file) {
        String[] columns = {OpenableColumns.DISPLAY_NAME};
        try (Cursor cursor = getContentResolver().query(file, columns, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !TextUtils.isEmpty(cursor.getString(0))) {
                return cursor.getString(0);
            }
        } catch (RuntimeException ignored) {
            // A provider can support opening a file without returning its display name.
        }
        return getString(R.string.audio_file);
    }

    private void playRadioStream() {
        String input = radioUrl.getText().toString().trim();
        URI address;
        try {
            address = new URI(input);
            if (!"https".equalsIgnoreCase(address.getScheme()) || address.getHost() == null) {
                radioUrl.setError(getString(R.string.invalid_url));
                return;
            }
        } catch (URISyntaxException e) {
            radioUrl.setError(getString(R.string.invalid_url));
            return;
        }
        radioUrl.setError(null);
        getPreferences(MODE_PRIVATE).edit().putString(LAST_RADIO_URL, input).apply();
        Uri stream = Uri.parse(address.toASCIIString()).normalizeScheme();
        controller.setMediaItem(mediaItem(stream, address.getHost()));
        controller.prepare();
        controller.play();
    }

    private static MediaItem mediaItem(Uri uri, String title) {
        return new MediaItem.Builder()
                .setUri(uri)
                .setMediaMetadata(new MediaMetadata.Builder().setTitle(title).build())
                .build();
    }

    private void togglePlayback() {
        if (controller.getPlayerError() != null || controller.getPlaybackState() == Player.STATE_IDLE) {
            controller.prepare();
            controller.play();
        } else if (controller.getPlaybackState() == Player.STATE_ENDED) {
            controller.seekToDefaultPosition();
            controller.play();
        } else if (controller.getPlayWhenReady()) {
            controller.pause();
        } else {
            controller.play();
        }
    }

    private void seekToProgress(int progress) {
        if (canSeek()) {
            long duration = controller.getDuration();
            controller.seekTo(Math.round(duration * (progress / (double) position.getMax())));
        }
    }

    private boolean canSeek() {
        return controller != null && controller.isCurrentMediaItemSeekable()
                && controller.getDuration() > 0;
    }

    private void render() {
        boolean connected = controller != null;
        boolean hasItem = connected && controller.getCurrentMediaItem() != null;
        chooseAudio.setEnabled(connected);
        playRadio.setEnabled(connected);
        playPause.setEnabled(hasItem);
        previous.setEnabled(hasItem && controller.hasPreviousMediaItem());
        next.setEnabled(hasItem && controller.hasNextMediaItem());
        position.setEnabled(canSeek());
        if (!connected) {
            updatePosition();
            return;
        }

        CharSequence title = controller.getMediaMetadata().title;
        nowPlaying.setText(hasItem && !TextUtils.isEmpty(title) ? title : getString(R.string.nothing_playing));
        boolean failed = controller.getPlayerError() != null;
        int state = controller.getPlaybackState();
        boolean canPause = hasItem && !failed && state != Player.STATE_ENDED
                && state != Player.STATE_IDLE && controller.getPlayWhenReady();
        playPause.setText(canPause ? R.string.pause : R.string.play);
        if (failed) {
            status.setText(R.string.playback_failed);
        } else if (state == Player.STATE_BUFFERING) {
            status.setText(R.string.buffering);
        } else {
            status.setText("");
        }
        updatePosition();
    }

    private void updatePosition() {
        if (draggingPosition) {
            return;
        }
        if (canSeek()) {
            long duration = controller.getDuration();
            long elapsed = controller.getCurrentPosition();
            position.setProgress((int) Math.round(elapsed / (double) duration * position.getMax()));
            String elapsedText = DateUtils.formatElapsedTime(elapsed / 1000);
            String durationText = DateUtils.formatElapsedTime(duration / 1000);
            time.setText(getString(R.string.progress_format, elapsedText, durationText));
        } else {
            position.setProgress(0);
            time.setText("");
        }
    }
}
