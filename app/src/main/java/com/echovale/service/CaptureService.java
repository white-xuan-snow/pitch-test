package com.echovale.service;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/**
 * 采集前台服务（阶段0 占位壳）。
 * 阶段4 起接入：通知通道、startForeground、生命周期托管活跃 AudioSource（麦克风/系统内录）。
 * 文件源不经过此服务。
 */
public class CaptureService extends Service {

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
