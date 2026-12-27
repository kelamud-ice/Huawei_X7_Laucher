package id.sonny.launcher;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.view.Choreographer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Wallpaper video + blur kaca real-time di GPU.
 * Render disinkronkan ke vsync (Choreographer) mengikuti refresh rate layar (LTPO 1-120Hz).
 * Blur Kawase dua tahap pada resolusi turun; skala adaptif bila frame telat.
 */
public class GlassVideoView extends GLSurfaceView implements GLSurfaceView.Renderer,
        SurfaceTexture.OnFrameAvailableListener, Choreographer.FrameCallback {

    public interface ReadyListener { void onSurfaceReady(SurfaceTexture texture); }

    private ReadyListener readyListener;
    private SurfaceTexture surfaceTexture;
    private int videoTexture;
    private int programVideo, programBlur, programComposite;
    private int fboA, texA, fboB, texB;
    private int width, height, smallW, smallH;
    private volatile boolean frameAvailable = false;
    private volatile boolean running = false;
    private float blurScale = 0.25f;
    private volatile int videoW = 0, videoH = 0;
    public void setVideoSize(int w, int h) { videoW = w; videoH = h; requestRender(); }
    private final float[] rectWidget = {0.04f, 0.70f, 0.44f, 0.16f};
    private final float[] rectRight = {0.52f, 0.70f, 0.44f, 0.16f};
    private final float[] rectDock = {0.04f, 0.02f, 0.92f, 0.11f};

    public void setGlassRects(float[] widget, float[] dock) {
        setGlassRects(widget, widget, dock);
    }

    public void setGlassRects(float[] left, float[] right, float[] dock) {
        System.arraycopy(left, 0, rectWidget, 0, 4);
        System.arraycopy(right, 0, rectRight, 0, 4);
        System.arraycopy(dock, 0, rectDock, 0, 4);
        requestRender();
    }
    private long lastFrameNs = 0;
    private int slowFrames = 0;

    private final FloatBuffer quad;
    private final float[] mvp = new float[16];

    private static final String VERT =
            "attribute vec4 aPos; attribute vec2 aUv; varying vec2 vUv;" +
            "void main(){ gl_Position=aPos; vUv=aUv; }";
    private static final String FRAG_VIDEO =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float; varying vec2 vUv;" +
            "uniform samplerExternalOES uTex; uniform mat4 uMvp;" +
            "void main(){ vec4 uv=uMvp*vec4(vUv,0.0,1.0); gl_FragColor=texture2D(uTex,uv.xy); }";
    private static final String FRAG_BLUR =
            "precision mediump float; varying vec2 vUv;" +
            "uniform sampler2D uTex; uniform vec2 uTexel; uniform float uOffset;" +
            "void main(){" +
            " vec4 c=texture2D(uTex,vUv)*4.0;" +
            " c+=texture2D(uTex,vUv+vec2(-uTexel.x,-uTexel.y)*uOffset);" +
            " c+=texture2D(uTex,vUv+vec2(uTexel.x,-uTexel.y)*uOffset);" +
            " c+=texture2D(uTex,vUv+vec2(uTexel.x,uTexel.y)*uOffset);" +
            " c+=texture2D(uTex,vUv+vec2(-uTexel.x,uTexel.y)*uOffset);" +
            " gl_FragColor=c/8.0; }";
    private static final String FRAG_COMPOSITE =
            "precision mediump float; varying vec2 vUv;" +
            "uniform sampler2D uBlur; uniform float uAlpha; uniform vec2 uTexel;" +
            "uniform vec4 uRect; uniform vec2 uRes; uniform float uRadius;" +
            "void main(){" +
            // Refraksi dalam: sampel digeser menjauhi pusat panel, makin kuat di tepi.
            " vec2 d=vUv-vec2(0.5,0.5);" +
            " float edge=smoothstep(0.18,0.5,length(d));" +
            " vec2 refr=d*edge*0.045;" +
            // Dispersi kromatik tipis di tepi kaca.
            " float r=texture2D(uBlur,vUv-refr*1.15).r;" +
            " float g=texture2D(uBlur,vUv-refr).g;" +
            " float b=texture2D(uBlur,vUv-refr*0.85).b;" +
            " vec3 c=vec3(r,g,b);" +
            // Saturasi dinaikkan agar warna di balik kaca terasa hidup.
            " float lum=dot(c,vec3(0.299,0.587,0.114));" +
            " c=mix(vec3(lum),c,1.28);" +
            // Kilau specular dari atas + rim light di tepi atas/bawah.
            " float spec=pow(max(0.0,1.0-abs((vUv.x+vUv.y)*0.5-0.82)*4.0),3.0)*0.45+pow(max(0.0,1.0-abs(vUv.y-0.92)*6.0),3.0)*0.35;" +
            " float rim=smoothstep(0.46,0.5,abs(d.y))*0.42+smoothstep(0.46,0.5,abs(d.x))*0.22;" +
            // Bayangan dalam di tepi bawah untuk kedalaman.
            " float innerShadow=smoothstep(0.5,0.30,vUv.y)*0.20;" +
            " c=c+spec+rim-innerShadow;" +
            " c=mix(c,vec3(1.0),0.04);" +
            " vec2 p=(vUv-uRect.xy)*uRes; vec2 halfSize=uRect.zw*uRes*0.5;" +
            " vec2 q=abs(p-halfSize)-halfSize+vec2(uRadius);" +
            " float sdf=length(max(q,0.0))+min(max(q.x,q.y),0.0)-uRadius;" +
            " float mask=1.0-smoothstep(-1.5,1.5,sdf);" +
            " gl_FragColor=vec4(c,uAlpha*mask); }";

    public GlassVideoView(Context context) {
        super(context);
        setEGLContextClientVersion(2);
        setRenderer(this);
        setRenderMode(RENDERMODE_WHEN_DIRTY);
        float[] verts = {-1,-1,0,0, 1,-1,1,0, -1,1,0,1, 1,1,1,1};
        quad = ByteBuffer.allocateDirect(verts.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(verts).position(0);
        android.opengl.Matrix.setIdentityM(mvp, 0);
    }

    public void setReadyListener(ReadyListener l) {
        readyListener = l;
        if (l != null && surfaceTexture != null) {
            final SurfaceTexture st = surfaceTexture;
            post(() -> l.onSurfaceReady(st));
        }
    }

    public void startVsync() {
        if (!running) { running = true; Choreographer.getInstance().postFrameCallback(this); }
    }

    public void stopVsync() { running = false; }

    @Override public void doFrame(long frameTimeNs) {
        if (!running) return;
        // Kualitas adaptif: bila frame berulang kali telat dari irama vsync,
        // turunkan resolusi blur agar gerakan tetap mulus.
        if (lastFrameNs > 0) {
            long deltaMs = (frameTimeNs - lastFrameNs) / 1000000;
            if (deltaMs > 20) {
                if (++slowFrames > 30 && blurScale > 0.125f) {
                    blurScale = 0.125f;
                    queueEvent(this::createFbos);
                    slowFrames = 0;
                }
            } else slowFrames = Math.max(0, slowFrames - 1);
        }
        lastFrameNs = frameTimeNs;
        if (frameAvailable) requestRender();
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override public void onFrameAvailable(SurfaceTexture st) { frameAvailable = true; }

    @Override public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        int[] tex = new int[1];
        GLES20.glGenTextures(1, tex, 0);
        videoTexture = tex[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexture);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        surfaceTexture = new SurfaceTexture(videoTexture);
        surfaceTexture.setOnFrameAvailableListener(this);
        programVideo = buildProgram(VERT, FRAG_VIDEO);
        programBlur = buildProgram(VERT, FRAG_BLUR);
        programComposite = buildProgram(VERT, FRAG_COMPOSITE);
        if (readyListener != null) {
            final SurfaceTexture st = surfaceTexture;
            post(() -> readyListener.onSurfaceReady(st));
        }
    }

    @Override public void onSurfaceChanged(GL10 gl, int w, int h) {
        width = w; height = h;
        GLES20.glViewport(0, 0, w, h);
        createFbos();
    }

    private void createFbos() {
        if (width == 0) return;
        smallW = Math.max(64, (int) (width * blurScale));
        smallH = Math.max(64, (int) (height * blurScale));
        int[] ids = new int[2];
        GLES20.glGenFramebuffers(2, ids, 0);
        fboA = ids[0]; fboB = ids[1];
        texA = makeTexture(smallW, smallH);
        texB = makeTexture(smallW, smallH);
    }

    private int makeTexture(int w, int h) {
        int[] tex = new int[1];
        GLES20.glGenTextures(1, tex, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0]);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        return tex[0];
    }

    private void drawQuad(int program) {
        int pos = GLES20.glGetAttribLocation(program, "aPos");
        int uv = GLES20.glGetAttribLocation(program, "aUv");
        quad.position(0);
        GLES20.glEnableVertexAttribArray(pos);
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 16, quad);
        quad.position(2);
        GLES20.glEnableVertexAttribArray(uv);
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(pos);
        GLES20.glDisableVertexAttribArray(uv);
    }

    @Override public void onDrawFrame(GL10 gl) {
        if (surfaceTexture == null || width == 0) return;
        if (frameAvailable) {
            surfaceTexture.updateTexImage();
            surfaceTexture.getTransformMatrix(mvp);
            if (videoW > 0 && videoH > 0 && width > 0 && height > 0) {
                float va = (float) videoW / videoH, sa = (float) width / height;
                float sx = 1f, sy = 1f;
                if (va > sa) sx = sa / va; else sy = va / sa;
                float[] crop = new float[16];
                android.opengl.Matrix.setIdentityM(crop, 0);
                android.opengl.Matrix.translateM(crop, 0, 0.5f, 0.5f, 0);
                android.opengl.Matrix.scaleM(crop, 0, sx, sy, 1f);
                android.opengl.Matrix.translateM(crop, 0, -0.5f, -0.5f, 0);
                float[] out = new float[16];
                android.opengl.Matrix.multiplyMM(out, 0, mvp, 0, crop, 0);
                System.arraycopy(out, 0, mvp, 0, 16);
            }
            frameAvailable = false;
        }
        // 1) Video ke FBO kecil (downscale).
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboA);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, texA, 0);
        GLES20.glViewport(0, 0, smallW, smallH);
        GLES20.glUseProgram(programVideo);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexture);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(programVideo, "uTex"), 0);
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(programVideo, "uMvp"), 1, false, mvp, 0);
        drawQuad(programVideo);

        // 2) Blur Kawase dua tahap (ping-pong).
        blurPass(texA, fboB, texB, 1.5f);
        blurPass(texB, fboA, texA, 3.0f);

        // 3) Komposit: video penuh, lalu panel kaca blur di area widget & dock.
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glViewport(0, 0, width, height);
        GLES20.glUseProgram(programVideo);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexture);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(programVideo, "uTex"), 0);
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(programVideo, "uMvp"), 1, false, mvp, 0);
        drawQuad(programVideo);

        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glUseProgram(programComposite);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texA);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(programComposite, "uBlur"), 0);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(programComposite, "uAlpha"), 0.88f);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(programComposite, "uTexel"), 1f / smallW, 1f / smallH);
        // Area widget (atas) dan dock (bawah), koordinat GL dari bawah.
        int rectLoc = GLES20.glGetUniformLocation(programComposite, "uRect");
        int resLoc = GLES20.glGetUniformLocation(programComposite, "uRes");
        GLES20.glUniform2f(resLoc, width, height);
        float density = getResources().getDisplayMetrics().density;
        GLES20.glUniform1f(GLES20.glGetUniformLocation(programComposite, "uRadius"), 36f * density);
        // Panel widget (atas) dan dock (bawah) sebagai rounded-rect di dalam frame.
        GLES20.glUniform4f(rectLoc, rectWidget[0], rectWidget[1], rectWidget[2], rectWidget[3]);
        drawQuad(programComposite);
        GLES20.glUniform4f(rectLoc, rectRight[0], rectRight[1], rectRight[2], rectRight[3]);
        drawQuad(programComposite);
        GLES20.glUniform4f(rectLoc, rectDock[0], rectDock[1], rectDock[2], rectDock[3]);
        drawQuad(programComposite);
        GLES20.glDisable(GLES20.GL_BLEND);
    }

    private void blurPass(int srcTex, int dstFbo, int dstTex, float offset) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dstFbo);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, dstTex, 0);
        GLES20.glViewport(0, 0, smallW, smallH);
        GLES20.glUseProgram(programBlur);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTex);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(programBlur, "uTex"), 0);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(programBlur, "uTexel"),
                1f / smallW, 1f / smallH);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(programBlur, "uOffset"), offset);
        drawQuad(programBlur);
    }

    private int buildProgram(String vert, String frag) {
        int vs = compile(GLES20.GL_VERTEX_SHADER, vert);
        int fs = compile(GLES20.GL_FRAGMENT_SHADER, frag);
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, vs);
        GLES20.glAttachShader(p, fs);
        GLES20.glLinkProgram(p);
        return p;
    }

    private int compile(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        return s;
    }
}
