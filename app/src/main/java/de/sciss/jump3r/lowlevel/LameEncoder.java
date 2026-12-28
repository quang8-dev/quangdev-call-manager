package de.sciss.jump3r.lowlevel;

import java.util.Arrays;

import de.sciss.jump3r.mp3.BRHist;
import de.sciss.jump3r.mp3.BitStream;
import de.sciss.jump3r.mp3.GainAnalysis;
import de.sciss.jump3r.mp3.GetAudio;
import de.sciss.jump3r.mp3.ID3Tag;
import de.sciss.jump3r.mp3.Lame;
import de.sciss.jump3r.mp3.LameGlobalFlags;
import de.sciss.jump3r.mp3.MPEGMode;
import de.sciss.jump3r.mp3.Parse;
import de.sciss.jump3r.mp3.Presets;
import de.sciss.jump3r.mp3.Quantize;
import de.sciss.jump3r.mp3.QuantizePVT;
import de.sciss.jump3r.mp3.Reservoir;
import de.sciss.jump3r.mp3.Takehiro;
import de.sciss.jump3r.mp3.Util;
import de.sciss.jump3r.mp3.VBRTag;
import de.sciss.jump3r.mp3.VbrMode;
import de.sciss.jump3r.mp3.Version;
import de.sciss.jump3r.mpg.Common;
import de.sciss.jump3r.mpg.Interface;
import de.sciss.jump3r.mpg.MPGLib;

/**
 * Wrapper for the jump3r encoder (Java port of LAME 3.98.4, LGPL 2.1+).
 *
 * This is a trimmed copy of the upstream de.sciss.jump3r.lowlevel.LameEncoder
 * with the javax.sound.sampled.AudioFormat dependency removed so it runs on
 * Android. Encoding behaviour is unchanged: PCM 16-bit little-endian in,
 * MPEG Layer III (MP3) frames out. See third_party/jump3r/README.md.
 *
 * @author Ken Handel (upstream), trimmed for QuangDev Call Manager
 */
public class LameEncoder {

	public static final int CHANNEL_MODE_STEREO = 0;
	public static final int CHANNEL_MODE_JOINT_STEREO = 1;
	public static final int CHANNEL_MODE_DUAL_CHANNEL = 2;
	public static final int CHANNEL_MODE_MONO = 3;
	public static final int CHANNEL_MODE_AUTO = -1;
	public static final int BITRATE_AUTO = -1;

	private final int channels;
	private final int sampleRate;
	private int effBitRate;
	private int effSampleRate;

	private LameGlobalFlags gfp;
	private Lame lame;
	private Version ver;

	/**
	 * @param sampleRate PCM sample rate, e.g. 16000 or 44100
	 * @param channels   1 (mono) or 2 (stereo)
	 * @param bitRateKbps CBR bitrate in kbit/s, e.g. 64 or 128
	 */
	public LameEncoder(int sampleRate, int channels, int bitRateKbps) {
		this.sampleRate = sampleRate;
		this.channels = channels;
		int brate = bitRateKbps;
		if (sampleRate < 32000 && brate > 160) brate = 160;
		int mode = channels == 1 ? CHANNEL_MODE_MONO : CHANNEL_MODE_JOINT_STEREO;
		int result = nInitParams(channels, sampleRate, -1, brate, mode, 5, false);
		if (result < 0) {
			throw new IllegalArgumentException(
					"parameters not supported by LAME (returned " + result + ")");
		}
	}

	private int nInitParams(int channels, int inSampleRate, int outSampleRate, int bitrate,
			int mode, int quality, boolean VBR) {
		lame = new Lame();
		GetAudio gaud = new GetAudio();
		GainAnalysis ga = new GainAnalysis();
		BitStream bs = new BitStream();
		Presets p = new Presets();
		QuantizePVT qupvt = new QuantizePVT();
		Quantize qu = new Quantize();
		VBRTag vbr = new VBRTag();
		ver = new Version();
		ID3Tag id3 = new ID3Tag();
		Reservoir rv = new Reservoir();
		Takehiro tak = new Takehiro();
		Parse parse = new Parse();
		BRHist hist = new BRHist();

		MPGLib mpg = new MPGLib();
		Interface intf = new Interface();
		Common common = new Common();

		lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg);
		bs.setModules(ga, mpg, ver, vbr);
		id3.setModules(bs, ver);
		p.setModules(lame);
		qu.setModules(bs, rv, qupvt, tak);
		qupvt.setModules(tak, rv, lame.enc.psy);
		rv.setModules(bs);
		tak.setModules(qupvt);
		vbr.setModules(lame, bs, ver);
		gaud.setModules(parse, mpg);
		parse.setModules(ver, id3, p);

		mpg.setModules(intf, common);
		intf.setModules(vbr, common);

		gfp = lame.lame_init();
		gfp.num_channels = channels;
		gfp.in_samplerate = inSampleRate;
		if (outSampleRate >= 0)
			gfp.out_samplerate = outSampleRate;
		if (mode != CHANNEL_MODE_AUTO) {
			gfp.mode = MPEGMode.values()[mode];
		}
		if (VBR) {
			gfp.VBR = VbrMode.vbr_default;
			gfp.VBR_q = quality;
		} else {
			if (bitrate != BITRATE_AUTO) {
				gfp.brate = bitrate;
			}
		}
		gfp.quality = quality;

		id3.id3tag_init(gfp);
		gfp.write_id3tag_automatic = false;
		gfp.findReplayGain = false; // voice recording: off to save CPU/battery

		int rc = lame.lame_init_params(gfp);
		effSampleRate = gfp.out_samplerate;
		effBitRate = gfp.brate;
		return rc;
	}

	public String getEncoderVersion() {
		return ver.getLameVersion();
	}

	public int getEffectiveBitRate() { return effBitRate; }
	public int getEffectiveSampleRate() { return effSampleRate; }
	public int getChannels() { return channels; }
	public int getSampleRate() { return sampleRate; }

	/**
	 * Encode PCM 16-bit little-endian samples.
	 * @return number of MP3 bytes written to {@code encoded} (may be 0)
	 */
	public int encodeBuffer(byte[] pcm, int offset, int length, byte[] encoded) {
		if (length < 0 || (offset + length) > pcm.length) {
			throw new IllegalArgumentException("inconsistent parameters");
		}
		int samplesRead = length / 2;
		int[] sampleBuffer = new int[samplesRead];
		int sampleIndex = samplesRead;
		for (int i = samplesRead * 2; (i -= 2) >= 0;) {
			sampleBuffer[--sampleIndex] = (pcm[offset + i] & 0xff) << 16
					| (pcm[offset + i + 1] & 0xff) << 24;
		}
		int p = samplesRead;
		samplesRead /= gfp.num_channels;
		int[][] buffer = new int[2][samplesRead];
		if (gfp.num_channels == 2) {
			for (int i = samplesRead; --i >= 0;) {
				buffer[1][i] = sampleBuffer[--p];
				buffer[0][i] = sampleBuffer[--p];
			}
		} else {
			Arrays.fill(buffer[1], 0, samplesRead, 0);
			for (int i = samplesRead; --i >= 0;) {
				buffer[0][i] = buffer[1][i] = sampleBuffer[--p];
			}
		}
		int res = lame.lame_encode_buffer_int(gfp, buffer[0], buffer[1], samplesRead,
				encoded, 0, encoded.length);
		if (res < 0) {
			if (res == -1) throw new ArrayIndexOutOfBoundsException("Encode buffer too small");
			throw new RuntimeException("crucial error in encodeBuffer: " + res);
		}
		return res;
	}

	/** Encode interleaved 16-bit samples held in a short array (mono or stereo). */
	public int encodeBuffer(short[] pcm, int offset, int length, byte[] encoded) {
		byte[] bytes = new byte[length * 2];
		for (int i = 0; i < length; i++) {
			short s = pcm[offset + i];
			bytes[i * 2] = (byte) (s & 0xff);
			bytes[i * 2 + 1] = (byte) ((s >> 8) & 0xff);
		}
		return encodeBuffer(bytes, 0, bytes.length, encoded);
	}

	public int encodeFinish(byte[] encoded) {
		return lame.lame_encode_flush(gfp, encoded, 0, encoded.length);
	}

	public void close() {
		lame.lame_close(gfp);
	}
}
