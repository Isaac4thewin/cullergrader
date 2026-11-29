package com.penguinpush.cullergrader.logic;

import com.penguinpush.cullergrader.config.AppConstants;
import com.penguinpush.cullergrader.media.*;

import static com.penguinpush.cullergrader.utils.Logger.logMessage;

import javax.swing.*;

import java.util.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

public class GroupingEngine {

    /** Marks a folder created by an export, so a later subfolder scan doesn't pick up the copies. */
    static final String EXPORT_MARKER = ".cullergrader-export";

    private boolean includeSubfolders = AppConstants.INCLUDE_SUBFOLDERS;

    public boolean isIncludeSubfolders() {
        return includeSubfolders;
    }

    public void setIncludeSubfolders(boolean includeSubfolders) {
        this.includeSubfolders = includeSubfolders;
    }

    private void collectImageFiles(File folder, List<File> imageFiles, Set<String> visited) {
        // guards against Windows junctions that point back up the tree
        try {
            if (!visited.add(folder.toPath().toRealPath().toString())) {
                return;
            }
        } catch (IOException e) {
            logMessage("couldn't open folder: " + folder.getAbsolutePath());
            return;
        }

        File[] entries = folder.listFiles();
        if (entries == null) {
            logMessage("couldn't read folder: " + folder.getAbsolutePath());
            return;
        }
        Arrays.sort(entries);

        for (File entry : entries) {
            if (entry.isFile()) {
                if (PhotoUtils.isImageFile(entry)) {
                    imageFiles.add(entry);
                }
            } else if (includeSubfolders && entry.isDirectory() && shouldScan(entry)) {
                collectImageFiles(entry, imageFiles, visited);
            }
        }
    }

    private boolean shouldScan(File folder) {
        String name = folder.getName();
        return !name.startsWith(".") // .Trashes, .thumbnails, etc.
                && !name.equalsIgnoreCase("$RECYCLE.BIN")
                && !Files.isSymbolicLink(folder.toPath())
                && !new File(folder, EXPORT_MARKER).exists();
    }

    public List<Photo> photoListFromFolder(File folder) {
        List<File> found = new ArrayList<>();
        collectImageFiles(folder, found, new HashSet<>());
        if (found.isEmpty()) {
            return Collections.emptyList();
        }
        File[] imageFiles = found.toArray(new File[0]);

        HashManager hashManager = new HashManager();
        List<Photo> photoList = hashManager.hashAllPhotos(imageFiles);

        hashManager.saveCache();

        // sort first by timestamp, and then by file name
        photoList.sort(Comparator
                .comparingLong(Photo::getTimestamp)
                .thenComparing(photo -> photo.getFile().getName())
                .thenComparing(Photo::getPath));

        return photoList;
    }

    public List<PhotoGroup> generateGroups(List<Photo> photoList, float timestampThreshold, float similarityThreshold) {
        // Filter out photos with null hashes (RAW files without previews, corrupted files, etc.)
        List<Photo> validPhotos = new ArrayList<>();
        for (Photo photo : photoList) {
            if (photo.getHash() != null) {
                validPhotos.add(photo);
            } else {
                logMessage("Skipping photo with null hash: " + photo.getFile().getName());
            }
        }

        List<PhotoGroup> groups = new ArrayList<>();
        PhotoGroup currentGroup = new PhotoGroup();

        for (int i = 0; i < validPhotos.size(); i++) {
            Photo current = validPhotos.get(i);

            if (currentGroup.getSize() == 0) {
                current.setIndex(0);
                currentGroup.addPhoto(current);
                continue;
            }

            Photo last = currentGroup.getPhotos().get(currentGroup.getSize() - 1);
            long deltaTime = Math.abs(current.getTimestamp() - last.getTimestamp());
            int hammingDistance = HashUtils.hammingDistance(current.getHash(), last.getHash());

            float deltaTimeSeconds = deltaTime / 1000;
            float hammingDistancePercent = 100 * ((float) hammingDistance) / (AppConstants.HASHED_WIDTH * AppConstants.HASHED_HEIGHT * 3);
            
            // add to the group if it's within time and hash thresholds, otherwise make a new one
            if (deltaTimeSeconds <= timestampThreshold && hammingDistancePercent <= similarityThreshold) {
                current.setIndex(last.getIndex() + 1);
                currentGroup.addPhoto(current);
            } else {
                currentGroup.setIndex(groups.size());
                currentGroup.applyDefaultSelectionStrategy();
                groups.add(currentGroup);
                currentGroup = new PhotoGroup();

                current.setIndex(0);
                currentGroup.addPhoto(current);
            }

            current.setMetrics(deltaTimeSeconds, hammingDistancePercent);

            logMessage("added " + current.getFile().getName() + " " + deltaTimeSeconds + " " + hammingDistancePercent + " to group " + groups.size());
        }

        logMessage("Filtered " + (photoList.size() - validPhotos.size()) + " photos with null hashes");

        // add the last group too
        if (currentGroup.getSize() > 0) {
            currentGroup.setIndex(groups.size());
            currentGroup.applyDefaultSelectionStrategy();
            groups.add(currentGroup);
        }

        return groups;
    }

}
