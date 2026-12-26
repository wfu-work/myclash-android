package com.xiaoxi.myclash.service.ipc;

import android.os.ParcelFileDescriptor;

interface ISnapshotObserver {
    oneway void onSnapshotGzip(in byte[] snapshotGzip, in ParcelFileDescriptor pipe, int size);
}
