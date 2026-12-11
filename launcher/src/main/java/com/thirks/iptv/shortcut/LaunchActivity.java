package com.thirks.iptv.shortcut;
public class LaunchActivity extends android.app.Activity {
 @Override public void onCreate(android.os.Bundle state) {
  super.onCreate(state);
  try {
   android.content.Intent intent = new android.content.Intent();
   intent.setClassName("com.thirks.iptv","com.thirks.iptv.MainActivity");
   intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
   startActivity(intent);
  } catch (android.content.ActivityNotFoundException | SecurityException e) {
   android.widget.Toast.makeText(this,"Install ThirksIPTV first.",android.widget.Toast.LENGTH_LONG).show();
  }
  finish();
 }
}
