// Desktop OpenGL through Debian GLVND, Mesa EGL and Zink. No Android GL API.
#define _GNU_SOURCE
#define GL_GLEXT_PROTOTYPES
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GL/glcorearb.h>
#include <wayland-egl.h>
#include "present.h"
#include <dirent.h>
#include <link.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

enum { W = 256, H = 256 };
#define EGL_CHECK(call) do { if (!(call)) { \
    fprintf(stderr, "%s failed: EGL %#x\n", #call, eglGetError()); return 1; } } while (0)

static int driver_loaded(struct dl_phdr_info *info, size_t size, void *data) {
    (void)size;
    (void)data;
    const char *name = strrchr(info->dlpi_name, '/');
    return name && !strcmp(name, "/turnip.so");
}

static int kgsl_open(void) {
    DIR *dir = opendir("/proc/self/fd");
    if (!dir) return 0;
    int found = 0;
    struct dirent *entry;
    while ((entry = readdir(dir))) {
        char path[512];
        ssize_t n = readlinkat(dirfd(dir), entry->d_name, path, sizeof(path)-1);
        if (n < 0) continue;
        path[n] = 0;
        if (!strcmp(path, "/dev/kgsl-3d0")) { found = 1; break; }
    }
    closedir(dir);
    return found;
}

static GLuint compile(GLenum type, const char *src) {
    GLuint shader = glCreateShader(type);
    glShaderSource(shader, 1, &src, NULL);
    glCompileShader(shader);
    GLint ok;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[1024] = {0};
        glGetShaderInfoLog(shader, sizeof(log), NULL, log);
        fprintf(stderr, "GLSL: %s\n", log);
        exit(1);
    }
    return shader;
}

static int draw(void) {
    const char *renderer = (const char *)glGetString(GL_RENDERER);
    printf("OpenGL %s\nGLSL %s\nRenderer: %s\n", glGetString(GL_VERSION),
           glGetString(GL_SHADING_LANGUAGE_VERSION), renderer);
    if (!renderer || !strcasestr(renderer,"zink") || !strcasestr(renderer,"adreno") ||
        !strstr(renderer,"660") || !dl_iterate_phdr(driver_loaded,NULL) || !kgsl_open()) {
        fputs("Expected Zink on Adreno 660 with Turnip and KGSL\n",stderr);
        return 1;
    }
    puts("Turnip loaded · /dev/kgsl-3d0 open");
    GLuint program = glCreateProgram();
    GLuint vert = compile(GL_VERTEX_SHADER,
        "#version 330 core\n"
        "void main(){ vec2 p=vec2((gl_VertexID<<1)&2,gl_VertexID&2);"
        "gl_Position=vec4(2.0*p-1.0,0,1); }");
    GLuint frag = compile(GL_FRAGMENT_SHADER,
        "#version 330 core\n"
        "uniform int phase; out vec4 color; void main(){"
        "ivec2 p=ivec2(gl_FragCoord.xy); int b=(p.x ^ p.y ^ phase) & 255;"
        "color=vec4(p.x, p.y, b, 255)/255.0; }");
    glAttachShader(program,vert);
    glAttachShader(program,frag);
    glLinkProgram(program);
    GLint ok;
    glGetProgramiv(program,GL_LINK_STATUS,&ok);
    if (!ok) {
        char log[1024] = {0};
        glGetProgramInfoLog(program,sizeof(log),NULL,log);
        fprintf(stderr,"link: %s\n",log);
        return 1;
    }
    GLuint vao, fbo, tex;
    glGenVertexArrays(1,&vao);
    glBindVertexArray(vao);
    glGenFramebuffers(1,&fbo);
    glBindFramebuffer(GL_FRAMEBUFFER,fbo);
    glGenTextures(1,&tex);
    glBindTexture(GL_TEXTURE_2D,tex);
    glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,W,H,0,GL_RGBA,GL_UNSIGNED_BYTE,NULL);
    glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex,0);
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) return 1;
    glViewport(0,0,W,H);
    glDisable(GL_DITHER);
    glUseProgram(program);
    static unsigned char pixels[H][W][4];
    FILE *out = fopen("gl.rgba","wb");
    if (!out) return 1;
    for (int phase = 0; phase <= 170; phase += 85) {
        glUniform1i(glGetUniformLocation(program,"phase"),phase);
        glDrawArrays(GL_TRIANGLES,0,3);
        glReadPixels(0,0,W,H,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
        GLenum error = glGetError();
        if (error) { fprintf(stderr,"GL error %#x\n",error); return 1; }
        for (int y=0; y<H; y++) for (int x=0; x<W; x++) {
            unsigned char expected[] = {x,y,x^y^phase,255};
            if (memcmp(pixels[y][x],expected,4)) {
                fprintf(stderr,"Mismatch phase=%d x=%d y=%d\n",phase,x,y);
                return 1;
            }
        }
        if (fwrite(pixels,1,sizeof(pixels),out) != sizeof(pixels)) return 1;
    }
    if (fclose(out)) return 1;
    glDeleteTextures(1,&tex);
    glDeleteFramebuffers(1,&fbo);
    glDeleteVertexArrays(1,&vao);
    glDeleteProgram(program);
    glDeleteShader(vert);
    glDeleteShader(frag);
    puts("OpenGL RGBA8 matched 3 x 65536");
    return 0;
}

static int animate(EGLDisplay display, EGLSurface surface) {
    GLuint program = glCreateProgram();
    glAttachShader(program,compile(GL_VERTEX_SHADER,
        "#version 330 core\n"
        "void main(){vec2 q=vec2((gl_VertexID<<1)&2,gl_VertexID&2);gl_Position=vec4(2.*q-1.,0,1);}"));
    glAttachShader(program,compile(GL_FRAGMENT_SHADER,
        "#version 330 core\n"
        "uniform float t; out vec4 color;"
        "void main(){vec2 p=(gl_FragCoord.xy-vec2(640,400))/400.;"
        "vec3 c=vec3(.02,.045,.109)+.025*vec3(p.y,0.,p.x);"
        "for(int i=0;i<6;i++){float k=float(i);"
        "vec2 q=p-vec2(.45*sin(t+k*.51),.24*cos(2.*t+k*.6));"
        "float a=atan(q.y,q.x);"
        "float d=abs(length(q)-.46-.105*cos(3.*a+2.*t+k*.55));"
        "vec3 ink=mix(vec3(.1,.86,.99),vec3(.99,.32,.48),k/5.);"
        "c+=ink*(.72*exp(-230.*d)+.13*exp(-16.*d));}"
        "color=vec4(c,1.);}"));
    glLinkProgram(program);
    GLint ok;
    glGetProgramiv(program,GL_LINK_STATUS,&ok);
    if (!ok) return 1;
    GLuint vao;
    glGenVertexArrays(1,&vao);
    glBindVertexArray(vao);
    glBindFramebuffer(GL_FRAMEBUFFER,0);
    glViewport(0,0,1280,800);
    glUseProgram(program);
    GLint phase = glGetUniformLocation(program,"t");
    EGLint width, height;
    eglQuerySurface(display,surface,EGL_WIDTH,&width);
    eglQuerySurface(display,surface,EGL_HEIGHT,&height);
    printf("Window %d x %d\n",width,height);
    for (unsigned i=0;;i++) {
        glUniform1f(phase,(i%720)*6.2831853f/720.f);
        glDrawArrays(GL_TRIANGLES,0,3);
        if (!i) {
            unsigned char px[4] = {0};
            glReadPixels(640,400,1,1,GL_RGBA,GL_UNSIGNED_BYTE,px);
            printf("center %d %d %d %d\n",px[0],px[1],px[2],px[3]);
        }
        if (glGetError()!=GL_NO_ERROR) return 1;
        EGL_CHECK(eglSwapBuffers(display,surface));
        if (i%60==0 && i<120000) printf("eglSwapBuffers %u\n",i+1);
    }
}

int main(int argc, char **argv) {
    setbuf(stdout,NULL);
    int window = argc == 2 && !strcmp(argv[1],"--wayland");
    if (window) present_open(1280,800);
    EGLDisplay display = window ?
        eglGetPlatformDisplay(EGL_PLATFORM_WAYLAND_KHR,present_display(),NULL) :
        eglGetPlatformDisplay(EGL_PLATFORM_SURFACELESS_MESA,EGL_DEFAULT_DISPLAY,NULL);
    EGL_CHECK(display != EGL_NO_DISPLAY);
    EGLint major, minor;
    EGL_CHECK(eglInitialize(display,&major,&minor));
    printf("EGL %d.%d · %s\n",major,minor,eglQueryString(display,EGL_VENDOR));
    EGL_CHECK(eglBindAPI(EGL_OPENGL_API));
    const EGLint attrs[] = {EGL_CONTEXT_MAJOR_VERSION,3,EGL_CONTEXT_MINOR_VERSION,3,
                            EGL_CONTEXT_OPENGL_PROFILE_MASK,EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT,EGL_NONE};
    EGLConfig config = EGL_NO_CONFIG_KHR;
    EGLSurface surface = EGL_NO_SURFACE;
    if (window) {
        EGLint count;
        const EGLint spec[] = {EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_BIT,
            EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_NONE};
        EGL_CHECK(eglChooseConfig(display,spec,&config,1,&count) && count);
        struct wl_egl_window *native = wl_egl_window_create(present_surface(),1280,800);
        EGL_CHECK(native);
        surface = eglCreatePlatformWindowSurface(display,config,native,NULL);
        EGL_CHECK(surface != EGL_NO_SURFACE);
    }
    EGLContext ctx = eglCreateContext(display,config,EGL_NO_CONTEXT,attrs);
    EGL_CHECK(ctx != EGL_NO_CONTEXT);
    EGL_CHECK(eglMakeCurrent(display,surface,surface,ctx));
    int rc = draw();
    if (window && !rc) return animate(display,surface);
    EGL_CHECK(eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT));
    EGL_CHECK(eglDestroyContext(display,ctx));
    EGL_CHECK(eglTerminate(display));
    return rc;
}
