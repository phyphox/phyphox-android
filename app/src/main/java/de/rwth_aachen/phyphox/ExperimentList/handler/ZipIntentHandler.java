package de.rwth_aachen.phyphox.ExperimentList.handler;

import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.os.AsyncTask;
import android.util.Log;

import org.apache.commons.io.FileUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import de.rwth_aachen.phyphox.ExperimentList.ExperimentListActivity;
import de.rwth_aachen.phyphox.PhyphoxFile;
import de.rwth_aachen.phyphox.SavedState;

//This asyncTask extracts a zip file to a temporary directory
//When it's done, it either opens a single phyphox file or asks the user how to handle multiple phyphox files
public class ZipIntentHandler extends AsyncTask<String, Void, String> {
    private Intent intent; //The intent to read from
    private WeakReference<ExperimentListActivity> parent;
    BluetoothDevice preselectedDevice = null;

    //The constructor takes the intent to copy from and the parent activity to call back when finished.
    public ZipIntentHandler(Intent intent, ExperimentListActivity parent) {
        this.intent = intent;
        this.parent = new WeakReference<ExperimentListActivity>(parent);
    }

    public ZipIntentHandler(Intent intent, ExperimentListActivity parent, BluetoothDevice preselectedDevice) {
        this.intent = intent;
        this.parent = new WeakReference<ExperimentListActivity>(parent);
        this.preselectedDevice = preselectedDevice;
    }

    //Copying is done on a second thread...
    protected String doInBackground(String... params) {
        PhyphoxFile.PhyphoxStream phyphoxStream = PhyphoxFile.openXMLInputStream(intent, parent.get());
        if (!phyphoxStream.errorMessage.isEmpty()) {
            return phyphoxStream.errorMessage;
        }

        //Copy the input stream to a random file name
        try (InputStream inputStream = phyphoxStream.inputStream) {
            File tempPath = new File(parent.get().getFilesDir(), "temp_zip");
            return extractZipStream(inputStream, tempPath);
        } catch (Exception e) {
            Log.e("zip", "Error loading zip file.", e);
            return "Error loading zip file: " + e.getMessage();
        }
    }

    static String extractZipStream(InputStream inputStream, File tempPath) throws IOException {
        try (InputStream source = inputStream) {
            //Prepare temporary directory
            if (tempPath.exists())
                FileUtils.deleteDirectory(tempPath);
            if (!tempPath.mkdirs())
                return "Could not create temporary directory to extract zip file.";

            //A saved state (saved-states.md) is recognised by its meta/state.csv and extracted as a whole;
            //any other archive yields only its experiments and res/ entries. The stream is the in-memory
            //copy, so a first pass over the entry names is cheap.
            boolean isState = false;
            if (source.markSupported()) {
                source.mark(Integer.MAX_VALUE);
                ZipInputStream scan = new ZipInputStream(source);
                ZipEntry scanned;
                while ((scanned = scan.getNextEntry()) != null) {
                    if (scanned.getName().equals(SavedState.STATE_CSV)) {
                        isState = true;
                        break;
                    }
                }
                source.reset();
            }

            try (ZipInputStream zis = new ZipInputStream(source)) {
                ZipEntry entry;
                byte[] buffer = new byte[2048];
                while ((entry = zis.getNextEntry()) != null) {
                    File f = new File(tempPath, entry.getName());
                    String canonicalPath = f.getCanonicalPath();
                    //Separator required: without it a sibling like "../temp_zipx.phyphox" would pass as a string prefix
                    if (!canonicalPath.startsWith(tempPath.getCanonicalPath() + File.separator)) {
                        return "Security exception: The zip file appears to be tempered with to perform a path traversal attack. Please contact the source of your experiment package or contact the phyphox team for details and help on this issue.";
                    }
                    if (!isState && !(entry.getName().endsWith(".phyphox") || f.getParentFile().getName().equals("res")))
                        continue;
                    if (entry.isDirectory()) {
                        f.mkdirs();
                        continue;
                    }
                    f.getParentFile().mkdirs();
                    try (FileOutputStream out = new FileOutputStream(f)) {
                        int size = 0;
                        while ((size = zis.read(buffer)) > 0) {
                            out.write(buffer, 0, size);
                        }
                    }
                }
            }

            //An incomplete or damaged state is refused as a whole rather than opened as the plain experiment
            if (isState) {
                String error = SavedState.validate(tempPath);
                if (error != null)
                    return error;
            }
            return "";
        }
    }

    @Override
    //Call the parent callback when we are done.
    protected void onPostExecute(String result) {
        parent.get().zipReady(result, preselectedDevice);
    }
}
