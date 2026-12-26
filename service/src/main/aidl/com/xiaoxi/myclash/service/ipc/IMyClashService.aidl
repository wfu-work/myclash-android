package com.xiaoxi.myclash.service.ipc;

import android.os.ParcelFileDescriptor;
import com.xiaoxi.myclash.service.ipc.IActionResult;
import com.xiaoxi.myclash.service.ipc.ISnapshotObserver;

interface IMyClashService {
    oneway void dispatchActionGzip(in byte[] actionGzip, in ParcelFileDescriptor yaml, int yamlSize, IActionResult callback);
    long queryTrafficPacked();
    void registerObserver(ISnapshotObserver observer, int fields);
    void unregisterObserver(ISnapshotObserver observer);
}
