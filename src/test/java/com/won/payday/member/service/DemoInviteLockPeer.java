package com.won.payday.member.service;

import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** 별도 JVM의 실제 OS 잠금. 합성 테스트 파일 외에는 접근하지 않는다. */
public final class DemoInviteLockPeer {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("synthetic ledger required");
        try (var channel = FileChannel.open(Path.of(args[0]), StandardOpenOption.WRITE);
             var lock = channel.lock()) {
            System.out.println("LOCKED");
            System.out.flush();
            System.in.read();
        }
    }
}
