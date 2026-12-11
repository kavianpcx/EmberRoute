package app.emberroute;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.io.InputStream;

@SuppressWarnings("deprecation")
public final class QrScanActivity extends Activity implements SurfaceHolder.Callback {
    private Camera camera;
    private SurfaceView surface;
    private TextView status;
    private boolean ready,done;
    private long nextFrame;

    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setBackgroundColor(0xff0a0a0a);root.setFitsSystemWindows(true);
        status=new TextView(this);status.setPadding(24,16,24,16);status.setTextColor(0xffeeeeee);status.setText("Point the rear camera at one config QR code.");
        root.addView(status);
        surface=new SurfaceView(this);surface.getHolder().addCallback(this);root.addView(surface,new LinearLayout.LayoutParams(-1,0,1));
        Button gallery=new Button(this);gallery.setText("Open QR image");gallery.setOnClickListener(v->
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE),2));root.addView(gallery);
        Button cancel=new Button(this);cancel.setText("Cancel");cancel.setOnClickListener(v->finish());root.addView(cancel);setContentView(root);
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{Manifest.permission.CAMERA},1);
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(code,permissions,grants);
        if(ready)open();else if(grants.length==0||grants[0]!=PackageManager.PERMISSION_GRANTED)status.setText("Camera not allowed. You can still open a QR image.");
    }
    @Override protected void onResume(){super.onResume();if(ready)open();}
    @Override protected void onPause(){release();super.onPause();}
    @Override public void surfaceCreated(SurfaceHolder holder){ready=true;open();}
    @Override public void surfaceDestroyed(SurfaceHolder holder){ready=false;release();}
    @Override public void surfaceChanged(SurfaceHolder holder,int f,int w,int h){}
    private void release(){
        Camera old=camera;camera=null;
        if(old!=null)try{old.setPreviewCallback(null);old.stopPreview();old.release();}catch(RuntimeException ignored){}
    }
    private void open(){
        if(done||camera!=null)return;
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){status.setText("Camera not allowed. You can still open a QR image.");return;}
        try{
            int id=-1;Camera.CameraInfo info=new Camera.CameraInfo();
            for(int i=0;i<Camera.getNumberOfCameras();i++){Camera.getCameraInfo(i,info);if(info.facing==Camera.CameraInfo.CAMERA_FACING_BACK){id=i;break;}}
            if(id<0)throw new IllegalStateException();
            camera=Camera.open(id);
            int rotation=getWindowManager().getDefaultDisplay().getRotation();
            int degrees=rotation==Surface.ROTATION_90?90:rotation==Surface.ROTATION_180?180:rotation==Surface.ROTATION_270?270:0;
            camera.setDisplayOrientation((info.orientation-degrees+360)%360);
            Camera.Parameters params=camera.getParameters();
            params.setPreviewFormat(ImageFormat.NV21);
            if(params.getSupportedFocusModes()!=null&&params.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            Camera.Size preferred=params.getPreviewSize();
            for(Camera.Size sz:params.getSupportedPreviewSizes())if(sz.width<=1280&&sz.width>=640&&sz.width>preferred.width&&preferred.width<1280)preferred=sz;
            params.setPreviewSize(preferred.width,preferred.height);camera.setParameters(params);
            int w=preferred.width,h=preferred.height;
            camera.setPreviewDisplay(surface.getHolder());camera.startPreview();
            status.setText("Point the rear camera at one config QR code.");
            camera.setPreviewCallback((raw,active)->{
                long now=SystemClock.elapsedRealtime();
                if(done||raw==null||raw.length<(long)w*h||now<nextFrame)return;
                nextFrame=now+180;
                decode(new PlanarYUVLuminanceSource(raw,w,h,0,0,w,h,false),false);
            });
        }catch(Exception e){release();status.setText("Camera unavailable. Open a QR image instead.");}
    }
    private void decode(LuminanceSource source,boolean showError){
        try{
            String value;
            try{value=new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source))).getText();}
            catch(ReaderException ex){value=new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source.invert()))).getText();}
            if(value==null||value.isEmpty()||value.length()>Profile.LIMIT)throw new IllegalArgumentException();
            done=true;setResult(RESULT_OK,new Intent().putExtra("value",value));finish();
        }catch(Exception ignored){if(showError)status.setText("No readable QR code found in that image.");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=2||result!=RESULT_OK||data==null||data.getData()==null)return;
        try{
            BitmapFactory.Options options=new BitmapFactory.Options(); options.inJustDecodeBounds=true;
            try(InputStream in=getContentResolver().openInputStream(data.getData())){BitmapFactory.decodeStream(in,null,options);}
            if(options.outWidth<1||options.outHeight<1)throw new IllegalArgumentException();
            options.inSampleSize=1;while(Math.max(options.outWidth,options.outHeight)/options.inSampleSize>1500)options.inSampleSize*=2;
            options.inJustDecodeBounds=false;
            Bitmap bitmap;
            try(InputStream in=getContentResolver().openInputStream(data.getData())){bitmap=BitmapFactory.decodeStream(in,null,options);}
            if(bitmap==null)throw new IllegalArgumentException();
            try{
                int w=bitmap.getWidth(),h=bitmap.getHeight();if(w>3000||h>3000)throw new IllegalArgumentException();
                int[] pixels=new int[w*h];bitmap.getPixels(pixels,0,w,0,0,w,h);
                decode(new RGBLuminanceSource(w,h,pixels),true);
            }finally{bitmap.recycle();}
        }catch(Exception invalid){status.setText("Could not read that QR image.");}
    }
}
