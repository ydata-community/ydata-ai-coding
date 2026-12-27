package com.ydata.aicoding.lab05;

import java.io.IOException;
import java.nio.file.Path;

public interface BillReconciler {
    ReconcileSummary reconcile(Path platformCsv, Path channelCsv, Path workDir) throws IOException;
}
