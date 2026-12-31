package com.aicallagent.app.cloud;

import java.io.*;
import java.net.*;
import java.util.Locale;
import javax.net.ssl.SSLException;

/** Fixed diagnostic labels only. Never return exception text. */
public final class TransportFailure {
    private TransportFailure(){}
    public static String kind(Throwable failure){
        for(int depth=0;failure!=null&&depth<8;depth++,failure=failure.getCause()){
            if(failure instanceof SSLException)return "TLS";
            if(failure instanceof SocketTimeoutException)return "TIMEOUT";
            if(failure instanceof SocketException){
                String text=failure.getMessage();text=text==null?"":text.toLowerCase(Locale.ROOT);
                if(text.contains("closed"))return "SOCKET_CLOSED";
                if(text.contains("reset"))return "SOCKET_RESET";
                if(text.contains("abort"))return "SOCKET_ABORT";
                if(text.contains("broken pipe"))return "SOCKET_PIPE";
                if(text.contains("unreachable"))return "SOCKET_UNREACHABLE";
                return "SOCKET";
            }
            if(failure instanceof EOFException)return "EOF";
            if(failure instanceof ProtocolException)return "PROTOCOL";
        }
        return "IO";
    }
    /** Fast, transient failures only. Slow timeouts do not double an already long wait. */
    public static boolean retryFast(String code,long elapsed){
        return elapsed>=0&&elapsed<4000&&code!=null
                &&(code.matches("NETWORK_(IO|DNS|CONNECT|TIMEOUT)")||code.matches("HTTP_(500|502|503|504)"));
    }
}
