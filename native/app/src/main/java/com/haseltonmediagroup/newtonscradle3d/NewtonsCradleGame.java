package com.haseltonmediagroup.newtonscradle3d;

import com.badlogic.gdx.*;
import com.badlogic.gdx.graphics.*;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g3d.*;
import com.badlogic.gdx.graphics.g3d.attributes.*;
import com.badlogic.gdx.graphics.g3d.environment.*;
import com.badlogic.gdx.graphics.g3d.utils.*;
import com.badlogic.gdx.math.*;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.utils.Array;
import com.badlogic.gdx.utils.GdxRuntimeException;
import com.badlogic.gdx.utils.TimeUtils;

public class NewtonsCradleGame extends ApplicationAdapter implements InputProcessor {
    public interface PlatformBridge {
        void impact(float strength);
        void sceneTouched(boolean grabbedBall);
    }

    private final PlatformBridge bridge;
    private PerspectiveCamera camera;
    private ModelBatch batch;
    private SpriteBatch backgroundBatch;
    private Environment env;
    private Model sphereModel, rodModel, stringModel, shadowModel;
    private Texture chromeTexture;
    private Texture studyBackground;
    private final Array<ModelInstance> balls = new Array<>();
    private final Array<ModelInstance> strings = new Array<>();
    private final Array<ModelInstance> frame = new Array<>();
    private final Array<ModelInstance> shadows = new Array<>();
    private Sound impactSound;
    private long lastImpactMs;

    private static final int N = 5;
    private static final float L = 3.05f;
    private static final float R = 0.49f;
    private static final float PIVOT_Y = 3.15f;
    // The native hinge remains at PIVOT_Y.  The suspension wire is visibly
    // fastened to the rail above it, so rendering must use the rail height.
    private static final float CABLE_ANCHOR_Y = 3.43f;
    private static final float SPACING = 0.98f;
    private static final float STRING_Z = 0.48f;
    private final float[] physicsState = new float[N * 3];
    private boolean nativeReady;
    private int grabbed = -1;
    private int activePointer = -1;
    private boolean paused, closeUp, soundEnabled = true;
    private int liftCount;
    private float liftTime, physicsTime;
    private static final float STEP = 1f / 120f;
    private float grabStartX;
    private float grabStartTheta;
    private long lastDragNanos;
    private float lastDragAngle;
    private float releaseAngularVelocity;

    public NewtonsCradleGame(PlatformBridge bridge) { this.bridge = bridge; }

    @Override public void create() {
        batch = new ModelBatch();
        backgroundBatch = new SpriteBatch();
        studyBackground = new Texture(Gdx.files.internal("study_background.jpg"));
        studyBackground.setFilter(Texture.TextureFilter.Linear,Texture.TextureFilter.Linear);
        camera = new PerspectiveCamera(42f, Gdx.graphics.getWidth(), Gdx.graphics.getHeight());
        // A restrained three-quarter view matches the desk photograph's
        // perspective while keeping both end balls easy to grab.
        camera.position.set(1.45f, 1.90f, 20.2f);
        camera.lookAt(0f, 1.28f, -.20f);
        camera.near = 0.1f; camera.far = 100f; camera.update();

        env = new Environment();
        env.set(new ColorAttribute(ColorAttribute.AmbientLight, 0.27f, 0.27f, 0.25f, 1f));
        // One dominant upper-left studio key light.  The rendered ground
        // shadows below use this same direction.
        env.add(new DirectionalLight().set(.91f, .88f, .80f, -.48f, -.80f, -.34f));
        env.add(new DirectionalLight().set(.31f, .35f, .38f, .84f, -.24f, -.48f));

        ModelBuilder mb = new ModelBuilder();
        chromeTexture=createChromeTexture();
        Material chrome = new Material(
                TextureAttribute.createDiffuse(chromeTexture),
                ColorAttribute.createDiffuse(new Color(.96f,.97f,1f,1f)),
                ColorAttribute.createEmissive(new Color(.035f,.04f,.052f,1f)),
                ColorAttribute.createSpecular(Color.WHITE),
                FloatAttribute.createShininess(180f));
        Material frameChrome = new Material(
                ColorAttribute.createDiffuse(new Color(0.34f,0.37f,0.43f,1f)),
                ColorAttribute.createSpecular(Color.WHITE),
                FloatAttribute.createShininess(180f));
        Material chromeWire = new Material(ColorAttribute.createDiffuse(new Color(.62f,.66f,.72f,1f)), ColorAttribute.createSpecular(Color.WHITE), FloatAttribute.createShininess(190f));
        Material shadowMat = new Material(
                ColorAttribute.createDiffuse(new Color(.01f,.012f,.016f,.42f)),
                new BlendingAttribute(GL20.GL_SRC_ALPHA,GL20.GL_ONE_MINUS_SRC_ALPHA,.42f));

        sphereModel = mb.createSphere(R*2, R*2, R*2, 64, 64, chrome, VertexAttributes.Usage.Position|VertexAttributes.Usage.Normal|VertexAttributes.Usage.TextureCoordinates);
        rodModel = mb.createCylinder(1f,1f,1f,32, frameChrome, VertexAttributes.Usage.Position|VertexAttributes.Usage.Normal);
        stringModel = mb.createCylinder(0.018f,1f,0.018f,16,chromeWire,VertexAttributes.Usage.Position|VertexAttributes.Usage.Normal);
        shadowModel = mb.createSphere(1f,.035f,.62f,32,8,shadowMat,VertexAttributes.Usage.Position|VertexAttributes.Usage.Normal);

        makeFrame();
        for(int i=0;i<N;i++) {
            balls.add(new ModelInstance(sphereModel));
            strings.add(new ModelInstance(stringModel));
            strings.add(new ModelInstance(stringModel));
            shadows.add(new ModelInstance(shadowModel));
        }
        try { impactSound = Gdx.audio.newSound(Gdx.files.internal("newton_clack.wav")); }
        catch (RuntimeException ignored) { impactSound = null; }
        nativeReady = NewtonPhysics.nativeCreate() != 0;
        if (!nativeReady) throw new GdxRuntimeException("Newton Dynamics failed to initialize");
        Gdx.input.setInputProcessor(this);
        reset();
    }

    private Texture createChromeTexture() {
        // A curved image of the study gives the metal the same lamp, window and
        // walnut tones as the desktop. Blend it into a silver base to keep the
        // small spheres legible even over the darkest part of the room.
        Pixmap room = new Pixmap(Gdx.files.internal("study_background.jpg"));
        Pixmap map = new Pixmap(512, 256, Pixmap.Format.RGBA8888);
        Color sample = new Color();
        for (int y = 0; y < map.getHeight(); y++) {
            float v = y / 255f;
            for (int x = 0; x < map.getWidth(); x++) {
                float u = x / 511f;
                float roomX = .5f + .49f * MathUtils.sin(MathUtils.PI2 * (u - .04f));
                int pixel = room.getPixel((int)(roomX * (room.getWidth() - 1)),
                        (int)((.04f + .88f * v) * (room.getHeight() - 1)));
                Color.rgba8888ToColor(sample, pixel);
                float silver = .13f + .55f * (1f - v)
                        + .27f * (float)Math.exp(-36f * Math.abs(v - .51f));
                float window = Math.max(0f, 1f - Math.abs(roomX - .94f) * 14f)
                        * MathUtils.clamp((.71f - v) * 5f, 0f, 1f);
                sample.mul(.48f).add(silver + window * .34f, silver + window * .33f,
                        silver + window * .31f, 0f);
                sample.a = 1f;
                map.drawPixel(x, y, Color.rgba8888(sample.clamp()));
            }
        }
        room.dispose();
        Texture texture = new Texture(map);
        map.dispose();
        texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        return texture;
    }

    private void makeFrame() {
        frame.clear();
        addRod(new Vector3(-2.82f,-0.56f,-.92f),new Vector3(-2.82f,3.43f,-.92f),.088f);
        addRod(new Vector3(-2.82f,-0.56f, .92f),new Vector3(-2.82f,3.43f, .92f),.088f);
        addRod(new Vector3( 2.82f,-0.56f,-.92f),new Vector3( 2.82f,3.43f,-.92f),.088f);
        addRod(new Vector3( 2.82f,-0.56f, .92f),new Vector3( 2.82f,3.43f, .92f),.088f);
        addRod(new Vector3(-2.82f,3.43f,-.92f),new Vector3(2.82f,3.43f,-.92f),.088f);
        addRod(new Vector3(-2.82f,3.43f, .92f),new Vector3(2.82f,3.43f, .92f),.088f);
        // Open lower rails and transverse feet replace the flat black slab so
        // the frame visibly rests on the photographed desktop.
        addRod(new Vector3(-2.82f,-.56f,-.92f),new Vector3(2.82f,-.56f,-.92f),.105f);
        addRod(new Vector3(-2.82f,-.56f, .92f),new Vector3(2.82f,-.56f, .92f),.105f);
        addRod(new Vector3(-2.82f,-.68f,-1.24f),new Vector3(-2.82f,-.68f,1.24f),.13f);
        addRod(new Vector3( 2.82f,-.68f,-1.24f),new Vector3( 2.82f,-.68f,1.24f),.13f);
    }

    private void addRod(Vector3 a, Vector3 b, float diameter){
        ModelInstance m=new ModelInstance(rodModel);
        setCylinderBetween(m,a,b);
        m.transform.scale(diameter,1f,diameter);
        frame.add(m);
    }

    private float baseX(int i){ return (i-(N-1)/2f)*SPACING; }

    void setPaused(boolean value) {
        paused = value;
        if (value && grabbed >= 0) {
            NewtonPhysics.nativeRelease(grabbed, 0f);
            grabbed = -1;
            activePointer = -1;
        }
    }

    void setSoundEnabled(boolean value) { soundEnabled = value; }
    void setCloseUp(boolean value) { closeUp = value; }

    void pull(int count) {
        reset();
        paused = false;
        liftCount = count == 2 ? 2 : 1;
        liftTime = 0f;
    }

    void reset(){
        if(nativeReady) NewtonPhysics.nativeReset();
        grabbed=-1;
        activePointer=-1;
        liftCount=0;
        physicsTime=0f;
        for(int i=0;i<N;i++) {
            physicsState[i*3]=baseX(i);
            physicsState[i*3+1]=PIVOT_Y-L;
            physicsState[i*3+2]=0f;
        }
        updateTransforms();
    }

    @Override public void render() {
        float dt = Math.min(Gdx.graphics.getDeltaTime(), .1f);
        if (!paused) advance(dt);
        frameCamera();
        updateTransforms();

        Gdx.gl.glViewport(0,0,Gdx.graphics.getWidth(),Gdx.graphics.getHeight());
        Gdx.gl.glClearColor(0.05f,0.035f,0.025f,1f);
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT|GL20.GL_DEPTH_BUFFER_BIT);
        backgroundBatch.getProjectionMatrix().setToOrtho2D(0,0,Gdx.graphics.getWidth(),Gdx.graphics.getHeight());
        backgroundBatch.begin();
        // Aspect-fill instead of stretching: preserve the room's perspective
        // and crop equal amounts from the left and right on narrow phones.
        float bgHeight=Gdx.graphics.getHeight();
        float bgWidth=bgHeight*studyBackground.getWidth()/(float)studyBackground.getHeight();
        if(bgWidth<Gdx.graphics.getWidth()){
            bgWidth=Gdx.graphics.getWidth();
            bgHeight=bgWidth*studyBackground.getHeight()/(float)studyBackground.getWidth();
        }
        backgroundBatch.draw(studyBackground,(Gdx.graphics.getWidth()-bgWidth)*.5f,(Gdx.graphics.getHeight()-bgHeight)*.5f,bgWidth,bgHeight);
        backgroundBatch.end();
        Gdx.gl.glClear(GL20.GL_DEPTH_BUFFER_BIT);
        batch.begin(camera);
        for(ModelInstance s:shadows) batch.render(s);
        for(ModelInstance m:frame) batch.render(m,env);
        for(ModelInstance s:strings) batch.render(s,env);
        for(ModelInstance b:balls) batch.render(b,env);
        batch.end();
    }

    private void advance(float dt) {
        if (liftCount > 0) {
            liftTime += dt;
            float t = Math.min(1f, liftTime / .42f);
            float angle = -.74f * t * t * (3f - 2f * t);
            for (int i = 0; i < liftCount; i++) poseBall(i, angle);
            if (t >= 1f) {
                for (int i = 0; i < liftCount; i++) NewtonPhysics.nativeRelease(i, 0f);
                liftCount = 0;
            }
            return;
        }
        physicsTime += dt;
        while (physicsTime >= STEP) {
            if (grabbed >= 0) NewtonPhysics.nativeSetAngle(grabbed, lastDragAngle);
            stepPhysics(STEP);
            physicsTime -= STEP;
        }
        if (grabbed >= 0) poseBall(grabbed, lastDragAngle);
    }

    private void poseBall(int index, float angle) {
        NewtonPhysics.nativeSetAngle(index, angle);
        physicsState[index * 3] = baseX(index) + L * MathUtils.sin(angle);
        physicsState[index * 3 + 1] = PIVOT_Y - L * MathUtils.cos(angle);
        physicsState[index * 3 + 2] = 0f;
    }

    private void frameCamera() {
        float left = -3.10f, right = 3.10f;
        for (int i = 0; i < N; i++) {
            left = Math.min(left, physicsState[i * 3] - R - .16f);
            right = Math.max(right, physicsState[i * 3] + R + .16f);
        }
        // Keep the scale steady on each swing. Only the close view follows a
        // ball by a small amount as it approaches the edge of the glass.
        float halfWidth = Math.max(closeUp ? 4.0f : 5.30f, (right - left) * .5f + .03f);
        float center = MathUtils.clamp(0f, right - halfWidth, left + halfWidth);
        float aspect = camera.viewportWidth / Math.max(1f, camera.viewportHeight);
        float distance = Math.max(closeUp ? 10f : 14f,
                halfWidth / (aspect * MathUtils.tanDeg(camera.fieldOfView * .5f)) + .65f);
        camera.position.set(center + distance * .071f, 1.28f + distance * .031f, distance);
        camera.up.set(Vector3.Y);
        camera.lookAt(center, 1.28f, -.20f);
        camera.update();
    }

    private void stepPhysics(float dt){
        float impulse=NewtonPhysics.nativeStep(dt,physicsState);
        float strength=MathUtils.clamp(impulse/2.2f,0f,1f);
        long now=TimeUtils.millis();
        if(strength>0.055f && now-lastImpactMs>=95L) {
            lastImpactMs=now;
            float volume=0.16f+strength*0.72f;
            if(soundEnabled && impactSound!=null) {
                long id=impactSound.play(volume);
                impactSound.setPitch(id,0.99f+MathUtils.random()*0.02f);
            }
            if(bridge!=null) bridge.impact(strength);
        }
    }

    private void updateTransforms(){
        for(int i=0;i<N;i++){
            float bx=baseX(i); float x=physicsState[i*3]; float y=physicsState[i*3+1]; float z=physicsState[i*3+2];
            balls.get(i).transform.setToTranslation(x,y,z);
            // Project the ball toward the lower-right from the same upper-left
            // key light.  Higher balls cast longer, softer shadows.
            float height=Math.max(0f,y+.58f);
            float stretch=1f+height*.24f;
            float fade=MathUtils.clamp(.48f-height*.055f,.22f,.48f);
            ModelInstance shadow=shadows.get(i);
            shadow.transform.idt().translate(x+height*.18f,-.565f,z+height*.15f).scale(stretch,1f,1f+height*.13f);
            ColorAttribute sc=shadow.materials.get(0).get(ColorAttribute.class,ColorAttribute.Diffuse);
            if(sc!=null) sc.color.a=fade;
            BlendingAttribute blend=shadow.materials.get(0).get(BlendingAttribute.class,BlendingAttribute.Type);
            if(blend!=null) blend.opacity=fade;
            Vector3 aFront=new Vector3(bx,CABLE_ANCHOR_Y,-STRING_Z), bFront=new Vector3(x,y,-R*.43f);
            Vector3 aBack=new Vector3(bx,CABLE_ANCHOR_Y,STRING_Z), bBack=new Vector3(x,y,R*.43f);
            setCylinderBetween(strings.get(i*2),aFront,bFront);
            setCylinderBetween(strings.get(i*2+1),aBack,bBack);
        }
    }

    private void setCylinderBetween(ModelInstance inst, Vector3 a, Vector3 b){
        Vector3 mid=new Vector3(a).add(b).scl(0.5f); Vector3 dir=new Vector3(b).sub(a); float len=dir.len();
        dir.nor(); Quaternion q=new Quaternion().setFromCross(Vector3.Y,dir);
        inst.transform.idt().translate(mid).rotate(q).scale(1f,len,1f);
    }

    @Override public boolean touchDown(int x,int y,int pointer,int button){
        if (activePointer >= 0) return false;
        Vector3 left=camera.project(new Vector3(physicsState[0],physicsState[1],physicsState[2]));
        Vector3 right=camera.project(new Vector3(physicsState[(N-1)*3],physicsState[(N-1)*3+1],physicsState[(N-1)*3+2]));
        float sy=Gdx.graphics.getHeight()-y;
        float dl=Vector2.dst(x,sy,left.x,left.y), dr=Vector2.dst(x,sy,right.x,right.y);
        float grabRadius=Gdx.graphics.getWidth()*.22f;
        boolean canGrab = !paused && liftCount == 0 && Math.min(dl,dr) <= grabRadius;
        bridge.sceneTouched(canGrab);
        if (!canGrab) return false;
        activePointer = pointer;
        grabbed=dl<dr?0:N-1;
        grabStartX=x;
        grabStartTheta=(float)Math.asin(MathUtils.clamp((physicsState[grabbed*3]-baseX(grabbed))/L,-1f,1f));
        lastDragAngle=grabStartTheta; releaseAngularVelocity=0f; lastDragNanos=TimeUtils.nanoTime(); return true;
    }
    @Override public boolean touchDragged(int x,int y,int pointer){
        if(grabbed<0 || pointer != activePointer)return false;
        float dx=(x-grabStartX)/(float)Math.max(1,Gdx.graphics.getWidth());
        float target=grabStartTheta+dx*2.7f;
        if(grabbed==0) target=Math.min(0.2f,target); else target=Math.max(-0.2f,target);
        target=MathUtils.clamp(target,-0.98f,0.98f);
        long now=TimeUtils.nanoTime(); float elapsed=Math.max((now-lastDragNanos)/1_000_000_000f,0.008f);
        releaseAngularVelocity=MathUtils.clamp((target-lastDragAngle)/elapsed,-2.2f,2.2f);
        lastDragAngle=target; lastDragNanos=now;
        poseBall(grabbed,target); return true;
    }
    @Override public boolean touchUp(int x,int y,int pointer,int button){ if(pointer != activePointer) return false; activePointer=-1; if(grabbed>=0) { if(TimeUtils.nanoTime()-lastDragNanos>80_000_000L) releaseAngularVelocity=0f; NewtonPhysics.nativeRelease(grabbed,releaseAngularVelocity); } grabbed=-1; return true; }
    @Override public boolean keyDown(int key){ if(key==Input.Keys.R) reset(); return false; }
    @Override public boolean keyUp(int key){return false;} @Override public boolean keyTyped(char c){return false;}
    @Override public boolean mouseMoved(int x,int y){return false;} @Override public boolean scrolled(float ax,float ay){return false;}
    @Override public boolean touchCancelled(int x,int y,int pointer,int button){if(pointer != activePointer) return false; activePointer=-1; if(grabbed>=0) NewtonPhysics.nativeRelease(grabbed,0f);grabbed=-1;return true;}

    @Override public void resize(int w,int h){ camera.viewportWidth=w;camera.viewportHeight=h;frameCamera(); }
    @Override public void dispose(){ if(nativeReady) NewtonPhysics.nativeDestroy(); batch.dispose(); backgroundBatch.dispose(); studyBackground.dispose(); sphereModel.dispose(); rodModel.dispose(); stringModel.dispose(); shadowModel.dispose(); if(chromeTexture!=null) chromeTexture.dispose(); if(impactSound!=null) impactSound.dispose(); }
}
