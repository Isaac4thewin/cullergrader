package com.penguinpush.cullergrader.logic;

import com.penguinpush.cullergrader.media.Photo;
import com.penguinpush.cullergrader.media.PhotoGroup;

import static com.penguinpush.cullergrader.utils.Logger.logMessage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import javax.swing.*;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class FileUtils {

    public static List<PhotoGroup> loadFolder(File path, GroupingEngine groupingEngine, float timestampThreshold, float similarityThreshold) {
        List<Photo> photos = groupingEngine.photoListFromFolder(path);

        return groupingEngine.generateGroups(photos, timestampThreshold, similarityThreshold);
    }

    public static void exportBestTakes(List<PhotoGroup> photoGroups, File targetFolder) {
        if (!targetFolder.exists()) {
            targetFolder.mkdirs();
        }

        // only mark folders that are new or empty, never one that already holds the user's files
        String[] existing = targetFolder.list();
        if (existing != null && existing.length == 0) {
            try {
                new File(targetFolder, GroupingEngine.EXPORT_MARKER).createNewFile();
            } catch (IOException e) {
                logMessage("couldn't mark export folder: " + targetFolder.getAbsolutePath());
            }
        }

        // if originals live in the target folder, existing files there must not be overwritten
        boolean holdsOriginals = photoGroups.stream()
                .flatMap(group -> group.getPhotos().stream())
                .anyMatch(photo -> isSameFile(photo.getFile().getAbsoluteFile().getParentFile(), targetFolder));

        // lower case, because Windows and macOS filenames are usually case-insensitive
        Set<String> usedNames = new HashSet<>();

        for (PhotoGroup group : photoGroups) {
            Set<Photo> selectedPhotos = group.getSelectedTakes();

            // Skip groups with 0 selections
            if (selectedPhotos.isEmpty()) {
                continue;
            }

            for (Photo photo : selectedPhotos) {
                File sourceFile = photo.getFile();
                String originalName = sourceFile.getName();
                String baseName = getBaseName(originalName);
                String extension = getExtension(originalName);

                // already where it would be copied to
                if (isSameFile(sourceFile, new File(targetFolder, originalName))) {
                    usedNames.add(originalName.toLowerCase(Locale.ROOT));
                    continue;
                }

                // Handle filename collisions
                String finalName = originalName;
                int count = 1;
                while ((holdsOriginals && new File(targetFolder, finalName).exists())
                        || !usedNames.add(finalName.toLowerCase(Locale.ROOT))) {
                    finalName = baseName + "_" + count++ + extension;
                }

                File destinationFile = new File(targetFolder, finalName);

                try {
                    Files.copy(sourceFile.toPath(), destinationFile.toPath(),
                            StandardCopyOption.REPLACE_EXISTING);
                    logMessage("copied file: " + sourceFile.getAbsolutePath() + " → " + finalName);
                } catch (IOException e) {
                    logMessage("couldn't copy file: " + sourceFile.getAbsolutePath());
                }
            }
        }
    }

    private static boolean isSameFile(File a, File b) {
        try {
            return a.exists() && b.exists() && Files.isSameFile(a.toPath(), b.toPath());
        } catch (IOException e) {
            return false;
        }
    }

    private static String getBaseName(String filename) {
        int lastDot = filename.lastIndexOf('.');
        return lastDot > 0 ? filename.substring(0, lastDot) : filename;
    }

    private static String getExtension(String filename) {
        int lastDot = filename.lastIndexOf('.');
        return lastDot > 0 ? filename.substring(lastDot) : "";
    }

    public static void exportGroupsJson(List<PhotoGroup> photoGroups, File jsonFile,
                                        float timeThreshold, float similarityThreshold) {
        // Create parent directories if needed
        File parentDir = jsonFile.getParentFile();
        if (parentDir != null && !parentDir.exists()) {
            parentDir.mkdirs();
        }

        // Build JSON structure
        Map<String, Object> root = new HashMap<>();
        root.put("totalGroups", photoGroups.size());
        root.put("totalPhotos", photoGroups.stream().mapToInt(PhotoGroup::getSize).sum());
        root.put("exportTimestamp", System.currentTimeMillis());

        Map<String, Float> thresholds = new HashMap<>();
        thresholds.put("timeThresholdSeconds", timeThreshold);
        thresholds.put("similarityThresholdPercent", similarityThreshold);
        root.put("thresholds", thresholds);

        List<Map<String, Object>> groupsList = new ArrayList<>();
        for (PhotoGroup group : photoGroups) {
            Map<String, Object> groupMap = new HashMap<>();
            groupMap.put("groupIndex", group.getIndex());
            groupMap.put("photoCount", group.getSize());

            List<String> selectedFilenames = new ArrayList<>();
            for (Photo selected : group.getSelectedTakes()) {
                selectedFilenames.add(selected.getFile().getName());
            }
            groupMap.put("selectedFilenames", selectedFilenames);

            List<Map<String, Object>> photosList = new ArrayList<>();
            for (Photo photo : group.getPhotos()) {
                Map<String, Object> photoMap = new HashMap<>();
                photoMap.put("filename", photo.getFile().getName());
                photoMap.put("path", photo.getPath());
                photoMap.put("timestamp", photo.getTimestamp());
                photoMap.put("hash", photo.getHash());
                photoMap.put("isSelected", photo.isSelected());

                List<Float> metrics = photo.getMetrics();
                if (metrics.size() >= 2) {
                    photoMap.put("deltaTimeSeconds", metrics.get(0));
                    photoMap.put("similarityPercent", metrics.get(1));
                }

                photosList.add(photoMap);
            }
            groupMap.put("photos", photosList);
            groupsList.add(groupMap);
        }
        root.put("groups", groupsList);

        // Write JSON file with pretty printing
        try (FileWriter writer = new FileWriter(jsonFile)) {
            Gson gson = new GsonBuilder().setPrettyPrinting().create();
            gson.toJson(root, writer);
            logMessage("Exported group information to: " + jsonFile.getAbsolutePath());
        } catch (IOException e) {
            logMessage("Failed to export JSON: " + e.getMessage());
            throw new RuntimeException("Failed to export JSON", e);
        }
    }
}
